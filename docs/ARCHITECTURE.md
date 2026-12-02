# Architecture

## Shape

A **modular monolith**: one deployable Spring Boot application and one PostgreSQL database, divided into modules with explicit contracts. No microservices — the boundaries are enforced in code (public interfaces, events, owned tables, route guards), so a module could be extracted later without redesigning the others.

```mermaid
flowchart LR
  subgraph Browser
    SPA[React SPA]
  end
  SPA -- "/api/v1 (Bearer access token)" --> API
  SPA -- "/api/v1/auth/refresh (HttpOnly cookie)" --> API
  subgraph App[Spring Boot application]
    API[Security filter chain\ncorrelation id · JWT · module guard]
    subgraph Core[Platform core]
      ID[platform.identity\nauth · roles · audit]
      NOTIF[platform.notifications]
      MODS[platform.modules\nregistry · events]
      INT[platform.integrations\nconnectors]
      AI[platform.ai\norchestrator · tools · actions]
      REP[reporting registry]
    end
    EMP[hr.employees]
    LEAVE[hr.leave]
    ATT[examples.attendance]
  end
  API --> Core & EMP & LEAVE & ATT
  LEAVE -- EmployeeDirectory interface --> EMP
  LEAVE -- events via outbox --> MODS
  MODS -- deliveries --> ATT
  AI -- allowlisted tools --> LEAVE
  AI -- provider adapter --> LLM[(Claude / Gemini / Groq / OpenAI)]
  App --> DB[(PostgreSQL)]
```

## Module rules

| Rule | How it is enforced |
|---|---|
| Each module declares id, version, dependencies, permissions, navigation, API prefixes, events | `ModuleDescriptor` returned by an `HrModule` bean |
| Dependencies are validated (presence, semver range, cycles) | `ModuleRegistryService` at startup and on activation |
| A module cannot be deactivated while an active module depends on it; core modules cannot be deactivated | `deactivate()` → `409 MODULE_IN_USE` / `422 MODULE_IS_CORE` |
| Inactive modules disappear from the API, navigation, reports, AI tools and event delivery | `ModuleGuardInterceptor`, navigation endpoint, `ReportRegistry`, `AiToolRegistry`, `EventDispatcher` |
| Deactivation never deletes data | registrations change status only; pending events are held and resume |
| Modules don't read each other's tables | `hr.leave` reads employees only through `EmployeeDirectory`; attendance only consumes events |
| Each module owns its migrations | `db/migration/<module>/` folders, see versioning below |
| No uploaded code | modules are classes in the deployed, versioned application package |

### Migration versioning
Flyway runs all module folders as one history. Versions are **globally ordered**; the first migration of each module used a reserved major (platform 1, employees 2, leave 3, attendance 9) and every later migration of any module takes the next global major (`V10_0__ai_providers.sql` is a platform migration). Never edit an applied migration.

## Request lifecycle

1. `CorrelationIdFilter` assigns/propagates `X-Correlation-Id` (also in logs and audit entries).
2. Spring Security validates the HS256 access token (issuer + expiry against the application clock) and builds a `CurrentUser` (user, organization, employee, roles, permissions). The organization **always** comes from the token, never from client input.
3. `ModuleGuardInterceptor` rejects routes of inactive modules.
4. Controllers check coarse permissions; services check resource scope (`LeaveAccess`: self / reporting line / organization; drafts private; medical data restricted).
5. Writes happen in one transaction with their audit entry and outbox event.
6. Errors are mapped to `{code, message, status, correlationId, fieldErrors, details}`.

## Leave engine

```mermaid
sequenceDiagram
  participant E as Employee
  participant S as LeaveRequestService
  participant V as LeaveValidationService
  participant L as BalanceLedgerService
  participant DB as PostgreSQL
  E->>S: submit (Idempotency-Key)
  S->>DB: pg_advisory_xact_lock(employee)
  S->>V: evaluate(dates, portions, policy@start, calendar)
  V->>L: ensureAllocations (idempotent)
  V-->>S: checks + chargeable days per year
  S->>L: post RESERVATION (row lock, unique key RES:req:year)
  S->>DB: request PENDING + decision history + audit + outbox event
  Note over S,DB: Approval: lock request row → re-validate → RESERVATION_RELEASE + CONSUMPTION (keys RESREL/CONS)
```

- **Deterministic calculator** (`LeaveCalculator`): pure function of dates, portions, working days, holidays and the policy flag "charge non-working days". Used by preview, submission, approval, reports, calendars, staffing and AI tools — they cannot disagree.
- **Ledger**: `leave_balance_transaction` is append-only with a unique idempotency key per posting (e.g. `CONS:<request>:<year>`), so retries and races cannot double-deduct. `leave_balance` is a cached projection updated under `SELECT … FOR UPDATE`; `/leave/balances/reconciliation` compares both.
- **Concurrency**: per-employee advisory lock for all leave mutations, row locks on requests and balances, optimistic `version` checks for stale screens (`409 STALE_DATA`) and status checks (`409 ALREADY_DECIDED`).
- **Policies** are immutable versions with effective dates; a request is evaluated with the version in force on its start date; approval re-evaluates and recalculates chargeable days if holidays changed.
- **Accrual**: UPFRONT (prorated by join month) or MONTHLY (credited for months employed on the 15th, cumulative rounding so 12 credits equal the annual figure). Carry-forward is computed once the new year starts, capped, and unused carried days expire after the configured months.
- **Year boundaries**: chargeable days are split per leave year and charged to each year's balance.

## AI request flow

```mermaid
sequenceDiagram
  participant U as User
  participant O as AiOrchestrator
  participant R as AiToolRegistry
  participant P as Provider adapter
  participant T as Tool (e.g. get_leave_summary)
  U->>O: question
  O->>R: tools allowed for user (permissions · active modules · enabled features)
  O->>P: system rules + question (pseudonymized) + tool schemas
  P-->>O: tool_use(name, input)
  O->>T: validate input strictly → execute with user's authority
  T-->>O: deterministic result (evidence) + minimized model data
  O->>P: tool_result (wrapped as untrusted data, pseudonymized)
  P-->>O: final text
  O-->>U: re-identified text + verified evidence cards + proposals (unexecuted)
  Note over O: provider missing/failing/refusing → deterministic planner runs the same tools
```

## Events

Outbox table → `EventDispatcher` fans out to subscribed `EventConsumer`s → each delivery runs in its own transaction together with the consumer's writes → retries with exponential backoff → `DEAD` after 5 attempts (retry from Modules page). Envelope: `eventId, type, version, sourceModule, organizationId, aggregateType, aggregateId, occurredAt, correlationId, payload`. Leave payloads contain ids, dates, portions and chargeable days only; medical leave types are reported as category `PROTECTED`.

## Data model (main tables)

```mermaid
erDiagram
  organization ||--o{ app_user : has
  organization ||--o{ department : has
  organization ||--o{ employee_profile : employs
  app_user |o--o| employee_profile : "login for"
  employee_profile }o--o| employee_profile : "reports to"
  leave_type ||--o{ leave_policy : "versioned by"
  employee_profile ||--o{ leave_balance : has
  leave_balance ||--o{ leave_balance_transaction : "ledger"
  employee_profile ||--o{ leave_request : submits
  leave_request ||--o{ approval_decision : history
  leave_request ||--o{ leave_document : attachments
  event_outbox ||--o{ event_delivery : "per consumer"
  organization ||--|| ai_configuration : configures
  ai_action_proposal }o--|| organization : "awaits confirmation"
```

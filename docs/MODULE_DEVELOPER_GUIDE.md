# Module developer guide

This guide shows how to add a module (for example a real Attendance module) without touching other modules. The working reference is `backend/src/main/java/com/hrp/examples/attendance/AttendanceExampleModule.java` — a deliberately small **example**, not a production attendance system.

## 1. Package layout

```
com.hrp.hr.attendance
├── AttendanceModule.java        # HrModule descriptor
├── api/                         # public interfaces other modules may use
├── domain/  service/  web/      # internal; nobody else imports these
└── ai/                          # optional AiTool beans
resources/db/migration/hr-attendance/V<next>_0__attendance.sql
```

Add the folder to `spring.flyway.locations`. Use the next **global** migration major (see ARCHITECTURE.md → Migration versioning). Prefix tables with the module name.

## 2. Descriptor

```java
@Component
public class AttendanceModule implements HrModule {
  public ModuleDescriptor descriptor() {
    return new ModuleDescriptor("hr.attendance", "Attendance", "1.0.0", "v1", ModuleKind.BUSINESS,
        "Clock-in/out and authorized absences.", false,                       // defaultActive
        List.of(new Dependency("hr.employees", ">=1.0.0 <2.0.0"),
                new Dependency("hr.leave", ">=1.0.0 <2.0.0")),
        List.of(PermissionDefinition.of("attendance.read", "Read attendance"),
                PermissionDefinition.sensitive("attendance.manage", "Correct attendance")),
        List.of(new NavigationEntry("attendance", "Attendance", "/attendance", "Clock", "Team", 130, List.of("attendance.read"))),
        List.of("/api/v1/attendance"),                                        // guarded while inactive
        List.of("attendance.day.closed"),                                     // events you publish
        List.of("leave.request.approved", "leave.request.cancelled"));       // events you consume
  }
  @Override public List<String> validateConfiguration() { return List.of(); } // block activation if misconfigured
  @Override public ModuleHealth health() { return ModuleHealth.up(); }
}
```

Permissions are registered automatically at startup. Grant them to roles with a migration (`INSERT INTO role_permission …`). The frontend sidebar is built from `GET /api/v1/platform/navigation`; add the page component to `frontend/src/App.tsx` and an icon name to `components/Icon.tsx` (icons are allowlisted).

## 3. Shared identity and employees

Use the published interface, never the employee tables:

```java
EmployeeDirectory directory;           // hr.employees public API
directory.find(orgId, employeeId);     // EmployeeRef: name, department, manager, join/exit, active
directory.reportingLine(orgId, mgrId); // for team scoping
```

Always take `organizationId` from `CurrentUser` (`CurrentUserProvider.get()`), never from request parameters, and add `organization_id` to every table and query.

## 4. Consuming events (idempotently)

```java
@Bean EventConsumer leaveProjector(JdbcTemplate jdbc) {
  return new EventConsumer() {
    public String consumerId() { return "hr.attendance:leave-projector"; }   // stable forever
    public String moduleId() { return "hr.attendance"; }                      // held while inactive
    public Set<String> eventTypes() { return Set.of("leave.request.approved"); }
    public void handle(EventEnvelope e) {
      if (e.version() != 1) throw new IllegalStateException("unsupported version"); // retried, then dead-lettered
      if (jdbc.update("insert into attendance_processed_event(event_id) values (?) on conflict do nothing", e.eventId()) == 0) return;
      // ... project e.payload() into your own tables
    }
  };
}
```

Delivery is at-least-once; `handle` runs in the same transaction that marks the delivery done. Throwing schedules a retry with backoff; after 5 attempts the delivery is `DEAD` and visible (and retryable) on the Modules page.

### Published leave events (v1)

| Type | Payload |
|---|---|
| `leave.request.submitted` / `.rejected` | `requestId, employeeId, category (STANDARD|PROTECTED), leaveTypeCode (omitted when PROTECTED), startDate, endDate, startPortion, endPortion, chargeableDays, status` |
| `leave.request.approved` | above + `absenceDays: [{date, portion}]` (charged days only) |
| `leave.request.cancelled` | above + `previousStatus` |
| `leave.balance.adjusted` | `employeeId, leaveTypeCode|PROTECTED, year, amount` |
| `employee.created` / `employee.updated` | `employeeId, status, departmentId, managerId, previousManagerId?, exitDate?` |
| `module.activated` / `module.deactivated` | `moduleId, version?` |

Additive fields may appear in the same version; removing or changing a field requires a new `version`, and publishers should emit both versions during migration.

## 5. Publishing events

Call `EventPublisher.publish(type, version, moduleId, orgId, aggregateType, aggregateId, payload)` inside your write transaction (it requires one). Never include free text, reasons, documents or medical details.

## 6. Reports

Register a `ReportProvider` bean (`id`, `moduleId`, `anyPermission`, typed parameters, `run(user, params)` returning `ReportResult`). Scope data to the user inside `run`. The report automatically appears on the Reports page, gets CSV export, and becomes available to the AI report tool (if you also add it there).

## 7. AI tools

Register `AiTool` beans: strict JSON schema, `onlyKeys` validation, `anyPermission`, `moduleId`, `feature`. Inside `execute`, enforce scope with your own access service, compute figures deterministically, register personal values with `ctx.sensitive(...)`, return minimal `modelData` plus `evidence` for the UI. Never change data in a tool — return a proposal via `AiActionService.propose(...)` and implement an `AiActionHandler` whose `prepare` re-validates and whose `execute` calls your normal service.

## 8. Notifications

Register a `NotificationTemplateProvider` bean and call `NotificationService.notify(org, userId, templateKey, params, link, dedupeKey)` inside your transaction. Use a deterministic `dedupeKey` to prevent duplicates.

## 9. External systems

Add a `ConnectorType` bean. Use only the `OutboundHttp` client from `ConnectorContext` (re-validates the destination against the allowlist, blocks private networks, never follows redirects, enforces timeouts). Credentials arrive decrypted only inside `ConnectorContext`.

## 10. Checklist and compatibility tests

- [ ] Descriptor with semver ranges for every dependency
- [ ] Migrations in your own folder with the next global version
- [ ] Every query organization-scoped; access checks in services
- [ ] Idempotent consumers; event versions checked
- [ ] Tests: activation/deactivation, dependency rejection, duplicate event delivery, cross-org isolation (see `ModulePlatformIT`, `AuthAndIsolationIT`)

## Upgrade and rollback

1. Ship the new package version (descriptor `version` bump). On startup the registry records the upgrade in the audit log and re-validates dependents' version ranges; a dependent whose range no longer matches is marked `FAILED` (visible on the Modules page) instead of running against an incompatible contract.
2. Migrations must be backward compatible for one release (expand → migrate → contract) so the previous package can still run.
3. Rollback = deploy the previous package. Flyway does not run down-migrations; restore from backup only if a migration was destructive (avoid that).

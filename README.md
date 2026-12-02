# Leave Management System

A Leave Management System built as a modular HR platform. Its first complete module is **Leave Management** (Casual, Sick, Earned and Maternity Leave) with ledger-backed balances, versioned policies, approvals, calendars, reports, staffing analysis, an exception queue and an **AI Copilot** that only uses authorized, deterministically computed data.

| Area | What is implemented |
|---|---|
| Platform core | JWT access tokens + rotating HttpOnly refresh cookie, roles/permissions, organization scoping, audit log, notifications (in-app + retried channels), transactional outbox events, module registry, connector framework, reporting registry |
| HR modules | `hr.employees` (profiles, departments, reporting lines), `hr.leave` (full module) |
| AI | Provider-independent layer (Anthropic Claude, Google Gemini, Groq, OpenAI, any allowlisted OpenAI-compatible endpoint), 15 allowlisted tools, deterministic fallback, preview-and-confirm actions, usage metering |
| Example module | `examples.attendance` — reference integration consuming leave events (inactive by default, not a product) |
| Frontend | React 19 + Vite + TypeScript (strict) + Tailwind 4 + shadcn-style components + Motion; light/dark, responsive, reduced-motion aware |

**Built to be easy for everyone**: each role sees only the menus it needs, and the dashboard shows just the essentials (balances, your requests, a single "waiting for approval" line when something needs you); **Ctrl + K** finds any page or action in plain words (or sends the question to the Copilot); phones get a bottom bar (Home · Apply · Requests · Calendar/Approvals · Ask); leave types are shown by name, not just code.

**Leave types**: Casual (CL), Sick (SL), Earned (EL) and Maternity (ML, 130 working days a year). **Combine leave types** spreads one continuous break over several types (for example 2 CL + 2 EL + 4 ML = 8 days). It suggests a split that uses leave which would lapse at year end, and submits every part together or none. The dashboard reminds employees when unused leave is about to lapse.

Planned modules (payroll, recruitment, …) appear in the module catalog as **planned, not installed** and cannot be activated.

## Quick start (local, no Docker or PostgreSQL install needed)

Moving to another computer? Follow [docs/SETUP_NEW_DEVICE.md](docs/SETUP_NEW_DEVICE.md).

Requirements: Java 21, Maven 3.9+, Node 22+.

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

The `local` profile starts an **embedded PostgreSQL** (data in `backend/.local-pg`), uses development-only keys and seeds a demo organization.

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173. Demo accounts (local profile only; password `Demo@12345`, override with `DEMO_PASSWORD`):

There are three tiers of access:

| Account | Role | Can do |
|---|---|---|
| employee@acme.test | Employee | apply for leave, own balances and requests, calendar, policies, Copilot |
| hr@acme.test | Department HR (Engineering) | everything an employee can, plus: see their department's leave and people, coverage, reports and exports, and approve leave of the department's employees |
| ops.hr@acme.test | Department HR (Operations) | same, for Operations (the local demo database created before this change uses `ops.lead@acme.test`) |
| admin@acme.test | Super Admin | everything: all departments, approving leave of HR staff, appointing and removing HR (with their login ID and password) under **Users & HR**, leave setup, balances, issues, employees, AI settings, modules, integrations, audit |

Approval chain: an employee's request goes to the HR of their department; a request from an HR person goes to a Super Admin; if a department has no HR, a Super Admin approves. Nobody approves their own request. HR cannot change policies, balances, AI settings or users.

### Enabling an AI model (Google AI Studio / Gemini is the default)

New organizations start with **Google Gemini** selected (`gemini-flash-latest`, an alias Google keeps pointed at its current Flash model). Until a key is entered the Copilot answers in deterministic mode. After saving the key, **Load models** lists the exact models that key can use; if **Test connection** reports a 404, pick one from that list.

1. Create a key at Google AI Studio (aistudio.google.com → *Get API key*).
2. Sign in as **admin@acme.test** → **AI settings** → provider *Google Gemini* → paste the key into **API key** → **Save provider** → **Test connection**.

Keys are encrypted with `SECRETS_MASTER_KEY`, never shown again and never returned by the API. Alternatively set `GEMINI_API_KEY` in the environment as a bootstrap key. Claude, Groq, OpenAI and other OpenAI-compatible endpoints remain selectable; `AI_DEFAULT_PROVIDER` changes the default for new organizations.

## Docker Compose

```bash
cp .env.example .env      # fill in DB_PASSWORD, JWT_SECRET, SECRETS_MASTER_KEY
docker compose up -d --build
```

Open http://localhost:8081. See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## Tests

```bash
cd backend && mvn verify          # unit + integration tests against an embedded PostgreSQL
cd frontend && npm run typecheck && npm test && npm run build
```

Results of the last run: [docs/TEST_REPORT.md](docs/TEST_REPORT.md).

## Documentation

- [Architecture and data flows](docs/ARCHITECTURE.md)
- [API conventions](docs/API.md) — live OpenAPI at `/api/v1/openapi`, Swagger UI at `/api/docs`
- [Module developer guide](docs/MODULE_DEVELOPER_GUIDE.md)
- [AI safety and privacy](docs/AI_SAFETY_AND_PRIVACY.md)
- [Deployment, backup and recovery](docs/DEPLOYMENT.md)
- [Test report](docs/TEST_REPORT.md)
- [Known limitations](docs/KNOWN_LIMITATIONS.md)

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

**Leave types** (demo seed): Casual (CL), Sick (SL), Earned (EL), Compensatory Off (CO, claimed for weekend or holiday work), Short Leave (SHL, taken by the hour), Leave Without Pay (LWP, unpaid), and special leave that is only for its own event: Maternity (ML, women, 130 working days a year), Paternity (PTL, men, 15 days), Bereavement (BRV, 5 days), Marriage (MRG, 5 days) and Restricted Holiday (RH, 2 optional festival days). Each type can be marked unpaid, special, and limited to women or men; an employee's gender (optional) decides Maternity and Paternity eligibility.

**Combine leave types** spreads one continuous break over several types (for example 3 CL + 2 LWP = 5 days). It suggests a split that uses general-purpose paid leave first (preferring leave that would lapse at year end) and fills any shortfall with Leave Without Pay, showing how many days will be deducted from salary. It submits every part together or none. The dashboard reminds employees when unused leave is about to lapse.

**Hourly leave**: a leave type marked "can be taken by the hour" accepts a number of hours (in 0.5 steps) on one day, charged as hours / working hours per day (8 by default, so 2 hours = 0.25 day).

**Regional holidays**: each employee can have a work location, and a holiday can apply to every location or to one only (for example Makar Sankranti for Bengaluru). Leave is never charged on a holiday of the employee's own location.

**Leave year**: HR picks the month the leave year starts in (Leave setup → Calendar & settings), for example April for April-March. Balances, accruals, carry-forward and year-end lapse follow it; a leave year is named after the year it starts in ("2026-27").

**Comp-off**: an employee who worked on a weekend or holiday claims it on the Comp-off page (within 60 days). Their manager or department HR approves it, which credits the Compensatory Off balance; unused comp-off lapses 90 days after the day worked (configurable).

**Leave encashment**: HR marks paid leave types as encashable (Encashment page → rules), with an optional yearly limit and a number of days that must stay in the balance. Employees request encashment of current-year days; department HR approves, which debits the balance with an `ENCASHMENT` ledger entry.

**Work from home and on duty**: on the WFH & on duty page employees ask to work from home or record official work away from the office. Neither uses a leave balance; the reporting manager approves. HR can cap WFH days per month, and managers see who is remote this week.

**Payroll export**: the *Payroll leave summary (LWP)* report (Reports page, HR only) lists each employee's working days, paid leave, unpaid leave (LWP), payable days, WFH / on-duty days and encashed days for a period; export it as CSV.

**CSV import** (Import data page): bulk-create employees (managers may refer to earlier rows) and load opening leave balances when moving from another system. A file is checked first and saved all-or-nothing; re-uploading the same balance file changes nothing.

**Calendar subscription**: Calendar → Subscribe creates a private iCal link for Google Calendar, Outlook or Apple Calendar with your leave, WFH days, holidays and (for managers) the team's approved leave. The link can be replaced or turned off at any time; only its hash is stored.

Planned modules (payroll, recruitment, …) appear in the module catalog as **planned, not installed** and cannot be activated.

## Quick start (local, no Docker or PostgreSQL install needed)

New here? Start with the [plain-language project guide](docs/PROJECT_GUIDE.md). Moving to another computer? Follow [docs/SETUP_NEW_DEVICE.md](docs/SETUP_NEW_DEVICE.md).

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
| neha.kapoor@nexora.in | Employee | apply for leave, own balances and requests, calendar, policies, Copilot |
| arjun.mehta@nexora.in | Employee who manages Neha (neha.kapoor@nexora.in) | everything an employee can, plus the first approval step for his reports, and delegating approvals while away |
| priya.sharma@nexora.in | Department HR (Engineering) | everything an employee can, plus: see their department's leave and people, coverage, reports and exports, and approve leave of the department's employees |
| kavya.nair@nexora.in | Department HR (Customer Success) | same, for Customer Success |
| admin@nexora.in | Super Admin | everything: all departments, approving leave of HR staff, appointing and removing HR (with their login ID and password) under **Users & HR**, leave setup, balances, issues, employees, AI settings, modules, integrations, audit |

Approval chain: a Super Admin sets up to 5 steps under **Leave setup → Approval chain**: reporting manager, department HR and Super Admin, each optionally only for requests of at least N days (the demo uses manager, then HR, then a Super Admin for 10+ days). The chain is fixed when a request is submitted; balances are only consumed at the last step, and a rejection at any step ends it. Steps with no approver (for example no manager) are skipped. Without a configured chain, a request goes to the HR of the employee's department; a request from an HR person goes to a Super Admin; if a department has no HR, a Super Admin approves. Nobody approves their own request. Approvers who are away can **delegate** their approvals to a colleague for a date range (Approvals page → Out of office). HR cannot change policies, balances, AI settings or users.

### Email notifications

Without SMTP settings, emails are only written to the log. To send real email, set these on the backend and restart:

| Variable | Example |
|---|---|
| `SMTP_HOST` | `smtp.gmail.com` (Gmail, needs an App Password), `smtp.office365.com`, `smtp.sendgrid.net` |
| `SMTP_PORT` | `587` |
| `SMTP_USERNAME` / `SMTP_PASSWORD` | your SMTP login |
| `MAIL_FROM` | `leave@yourcompany.com` |
| `PUBLIC_URL` | address users open, used for links in emails |

Then sign in as a Super Admin → **Integrations** → **Send test email**.

### Enabling an AI model (Google AI Studio / Gemini is the default)

New organizations start with **Google Gemini** selected (`gemini-flash-latest`, an alias Google keeps pointed at its current Flash model). Until a key is entered the Copilot answers in deterministic mode. After saving the key, **Load models** lists the exact models that key can use; if **Test connection** reports a 404, pick one from that list.

1. Create a key at Google AI Studio (aistudio.google.com → *Get API key*).
2. Sign in as **admin@nexora.in** → **AI settings** → provider *Google Gemini* → paste the key into **API key** → **Save provider** → **Test connection**.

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

- **[Project guide in plain words](docs/PROJECT_GUIDE.md)**: what the system does, every feature step by step, and how to run it
- [Architecture and data flows](docs/ARCHITECTURE.md)
- [API conventions](docs/API.md) — live OpenAPI at `/api/v1/openapi`, Swagger UI at `/api/docs`
- [Module developer guide](docs/MODULE_DEVELOPER_GUIDE.md)
- [AI safety and privacy](docs/AI_SAFETY_AND_PRIVACY.md)
- [Deployment, backup and recovery](docs/DEPLOYMENT.md)
- [Test report](docs/TEST_REPORT.md)
- [Known limitations](docs/KNOWN_LIMITATIONS.md)

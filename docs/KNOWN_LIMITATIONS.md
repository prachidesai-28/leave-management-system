# Known limitations and incomplete items

Honest list of what this release does not do, or does only partially.

## Verification gaps
- **Docker artifacts are untested**: Dockerfiles and `docker-compose.yml` were written but not built or run (Docker unavailable on the build machine).
- **Live AI providers untested**: the Gemini adapter (default) is tested against a local fake of the `generateContent` API (request shape, key header, function-calling round trip, safety blocks, HTTP errors); the Claude (official Java SDK) and OpenAI-compatible (Groq, OpenAI, custom) adapters compile and follow the documented wire formats. No request to a real provider has been made from this machine. Use **AI settings → Test connection** after entering a key. Model ids are free text; defaults are suggestions.
- **No browser E2E suite**; critical flows are covered by API-level end-to-end tests plus manual checks.
- No load testing, profiling or automated accessibility (axe) audit.

## Leave rules
- Leave year = calendar year (no fiscal-year configuration).
- UPFRONT allocations use the policy in force on 1 January (or at joining); a mid-year change to an UPFRONT allocation applies from the next year. MONTHLY accrual follows mid-year policy versions month by month.
- No clawback of upfront allocation when an employee exits mid-year; requests after the exit date are blocked.
- Carry-forward is computed once, when the new year starts; prior-year changes after that are not re-carried.
- Holidays are organization-wide (no location or department calendars).
- Approval chains are organization-wide (not per department or leave type), with at most one step per approver kind (manager, department HR, Super Admin). Requests waiting past the approval SLA are flagged but not escalated automatically. A Super Admin deciding a step completes only that step.
- Gender eligibility (Maternity, Paternity) applies only when the employee's gender is recorded; employees with no recorded gender stay eligible and HR decides at approval. Combined leave uses whole days only.
- Leave Without Pay is not yet exported to payroll and has no annual cap (only a per-request maximum). Compensatory Off is credited by HR as a balance adjustment; there is no employee "I worked on a holiday" request yet.
- Existing organizations keep their leave types after an upgrade: the migration only marks ML as women-only special leave. Add PTL, LWP, CO, BRV, MRG and RH under **Leave setup** (the demo seed creates them).
- Each HR account looks after exactly one department; several HR accounts can share a department. The former Manager role is retired: managers are plain employees and "Reports to" is informational.
- Backdated leave is capped at 60 days when a policy allows it.

## Platform
- **Email delivery** goes through SMTP when `SMTP_HOST` is set (otherwise a development channel logs masked addresses). Emails are not translated, users cannot opt out per notification type yet, and approve/reject links open the app (no one-click approval from the email).
- Multi-organization: data model, scoping and isolation tests are in place, but there is no UI to create organizations; the first org and platform admin are created by SQL or demo seed. Module activation is platform-wide, not per organization.
- Rate limits (login per IP, AI per user) are in-memory per instance.
- Concurrent refreshes from **several browser tabs** can trip refresh-token reuse detection and sign the user out (refresh is single-flight only within a tab).
- Connector framework ships two demonstration connectors (outbound signed webhook test, inbound signed webhook logger); vendor connectors (payroll, attendance devices, calendars, IdP) are not built.
- `examples.attendance` is a reference integration only (projects approved leave into authorized-absence rows); it is not an attendance product.
- Planned modules are catalog entries only.
- OpenAPI/Swagger UI are enabled by default; disable or protect them in production.
- Scheduled briefings run at 07:00 server time, not each organization's timezone.

## AI
- Responses are returned whole (no token streaming).
- Policy retrieval is lexical (BM25-style), not embedding-based.
- Conversation context sent to the model is limited to the last 6 turns (text only).
- Pseudonymization replaces names, emails and employee codes that tools return; names typed by the user in the question itself are sent as typed.

## UI
- Editing an employee splits the stored full name at the first space into first/last name.
- Calendar month view only (no week/agenda views); large organizations should filter by department.
- The login page shows local demo accounts in development builds only.
- Changing the leave year start month does not move existing balances: change it before a leave year starts, then review balances (allocations for the new year are credited from its first day).
- Hourly leave occupies the whole date for overlap checks, so an employee takes at most one hourly or half-day leave per day. Hours are not tracked against a time clock.
- Comp-off expiry lapses the smaller of the claim and the remaining Compensatory Off balance; leave is not matched to specific claims.
- Regional holidays match the employee's work location by name (case-insensitive); there is no separate location master list.
- Encashment is limited to the current leave year and does not compute an amount of money: payroll converts the exported days using its own pay rates.
- WFH and on-duty requests are full working days only (no half days) and do not block applying for leave on the same dates; the WFH request is rejected only if leave was already requested.
- Employee import does not update existing employees (rows with an existing code are reported as errors) and creates logins only when `initial_password` is given.
- The calendar feed covers 90 days back to about 13 months ahead and is cached by calendar apps (often for several hours), so changes may appear late.


## Housekeeping
- During setup a Maven log file was written to `D:\mvn-deps.log`, outside the project. It is safe to delete.

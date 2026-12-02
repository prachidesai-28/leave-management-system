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
- Single-level approval (department HR for employees, Super Admin for HR staff and for departments without HR); no multi-step chains, delegation or out-of-office substitutes.
- Maternity Leave (ML, 130 working days a year) is offered to every employee: there is no gender or eligibility field yet, and the combined-leave suggestion includes ML like any other non-medical type. Combined leave uses whole days only.
- Each HR account looks after exactly one department; several HR accounts can share a department. The former Manager role is retired: managers are plain employees and "Reports to" is informational.
- Backdated leave is capped at 60 days when a policy allows it.

## Platform
- **Email delivery** uses a development channel that logs (masked) instead of sending; a real SMTP/email-provider channel must be added as a `NotificationChannel`.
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

## Housekeeping
- During setup a Maven log file was written to `D:\mvn-deps.log`, outside the project. It is safe to delete.

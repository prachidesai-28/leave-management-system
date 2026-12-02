# Test report

Run on 2026-10-20, Windows 11, Java 21.0.12 (Temurin), Maven 3.9.16, Node 24.19. Backend tests use a real embedded PostgreSQL 16 started by the test context; "today" is fixed at Monday 2026-10-19 10:00 IST so date rules are deterministic.

## Backend — `mvn -B verify` → BUILD SUCCESS, 65 tests, 0 failures, 0 errors

| Suite | Tests | Covers |
|---|---|---|
| `LeaveCalculatorTest` | 12 | combined-leave split into consecutive working-day blocks (weekend + holiday skipped, mismatched totals rejected); weekends, holidays, half days, invalid portions, span limit, year-boundary split, leap day, 6-day week, half-day-aware overlap |
| `UnitSafeguardsTest` | 6 | semver ranges, SSRF validator (http, unlisted host, credentials in URL, odd port, loopback, metadata IP, suffix spoofing), webhook HMAC (tamper, wrong key, replay window), AES-GCM secrets (random IV, tamper detection), CSV formula injection, proration and half-day rounding |
| `LeaveWorkflowIT` | 17 | combined leave: suggested split 2 CL + 2 EL + 4 ML for 8 working days, a part breaking its own rule rolls back every part, day-count mismatch and duplicate types rejected, parts share a group id and reach the department HR; three-tier approval chain: department HR approves its employees, a second HR in the same department cannot approve HR leave, other-department HR cannot see it, Super Admin approves it; Super Admin appoints HR with a new login ID and password, the new HR sees only their department, removal revokes access; department transfer re-routes pending approvals; reserve → approve → consume ledger sequence; idempotent duplicate submission; overlap vs complementary half day; insufficient balance, notice, backdating, invalid dates, zero chargeable days; self-approval, other-team manager, peer access; stale version and double decision; rejection needs reason and releases reservation; cancellation reverses consumption; **concurrent approvals → exactly one decision and one deduction**; **6 concurrent submissions against 3 days → exactly 3 succeed, balance never negative, ledger reconciles**; required document blocks approval, magic-byte file check, medical document/reason restricted from manager; manager reassignment re-routes approvals; policy version applies from its effective date; year-boundary charge split |
| `GeminiProviderTest` | 6 | Gemini adapter against a local fake `generateContent` server: model listing keeps only chat-capable models, 404 carries the provider's own message, API key sent only in the `x-goog-api-key` header, system instruction, tool declarations without unsupported schema keys, function call → function response round trip with the model turn (incl. thought signature) replayed unchanged, safety blocks → refusal, 400/403/429 mapping, unsafe model names and missing keys rejected |
| `AiSafeguardsIT` | 12 | deterministic answer with verified evidence when no provider; employee cannot reach HR tools; API key encrypted and never returned, HR cannot change provider; model offered only authorized tools and a prompt-injected call to an HR tool is refused with no proposal created; tool data wrapped as untrusted and names pseudonymized then re-identified; malformed/unknown tool input rejected; provider timeout → deterministic fallback + usage record; refusal fallback; "no data retrieved" notice when the model answers without tools; proposals need authorized confirmation, execute once, audited as AI-assisted; bulk confirmation phrase; per-user rate limit; approval assistant never changes request state |
| `AuthAndIsolationIT` | 7 | HttpOnly SameSite=Strict refresh cookie and 15-min token; account lockout; refresh rotation, anti-CSRF header, reuse detection revoking the family; 401 on missing/invalid token; role boundaries (employee, department HR without platform/AI/audit/org-wide access, Super Admin); cross-organization isolation (requests, employees, balances, leave types, org search); error envelope without internals |
| `ModulePlatformIT` | 5 | dependency-blocked deactivation, core modules, planned modules, HR cannot manage modules; deactivated module returns `MODULE_DISABLED` and keeps data, reactivation; example attendance module consumes approval events, redelivery does not duplicate rows, payload has no reason; **failing email channel recorded as FAILED while approval succeeds**; SSRF-blocked connector, signed webhook accepted, forged one rejected |

## Frontend

| Command | Result |
|---|---|
| `npm run typecheck` (strict TS, `noUncheckedIndexedAccess`) | passed, 0 errors |
| `npm test` (Vitest + Testing Library) | 2 files, 9 tests passed — API error mapping, network errors, **single-flight token refresh under concurrent 401s**, anti-CSRF header; formatting; accessible check labels; modal dialog name + Escape; loading button blocks double submit |
| `npm run build` | passed (code-split vendor chunks, no size warnings) |

## Manual verification in a browser (local profile, demo data)

Checked in the in-app browser: sign-in as employee, department HR and Super Admin with role-based menus, Users & HR page and Appoint HR dialog, Ctrl+K command search opening the leave form, phone layout with bottom shortcut bar, HR dashboard with live figures, approvals inbox with review packet, organization calendar with holidays and pending striping, AI settings page with provider selection, session surviving full-page navigation (after fixing a concurrent-refresh bug found during this check). The Copilot was exercised through the API in deterministic mode (pending approvals, EL accrual policy, overlapping absences next week, monthly utilization report, "open the team calendar", own balance).

## Not executed

- Browser end-to-end automation (Playwright/Cypress) — not set up.
- Docker image builds and `docker compose up` — Docker is not installed on this machine.
- Calls to real AI providers other than Gemini. Gemini was checked manually with the administrator's Google AI Studio key: connection test, model listing and a Copilot balance question answered in AI mode with tool evidence. Anthropic, Groq and OpenAI adapters are covered only by compilation and a scripted provider.
- Load/performance testing and an automated accessibility audit (axe).

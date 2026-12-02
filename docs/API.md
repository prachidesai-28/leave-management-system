# API conventions

- **Base path / versioning**: `/api/v1`. Breaking changes require `/api/v2` alongside v1; modules declare their `apiVersion` in the descriptor.
- **OpenAPI**: `GET /api/v1/openapi` (JSON), Swagger UI at `/api/docs`. Disable both in production with `springdoc.api-docs.enabled=false` / `springdoc.swagger-ui.enabled=false` if they should not be public.
- **Authentication**: `POST /api/v1/auth/login` returns a 15-minute access token (send as `Authorization: Bearer …`) and sets the `hrp_refresh` cookie (HttpOnly, SameSite=Strict, Secure in production, path `/api/v1/auth`). `POST /api/v1/auth/refresh` and `/logout` require header `X-HRP-Request: 1`. Refresh tokens rotate; replaying an old one revokes the whole session family.
- **Authorization**: every endpoint checks permissions server-side; resources outside the caller's scope return `404` (no existence leak), missing permissions `403`.
- **Errors**:
  ```json
  {"code":"POLICY_VALIDATION_FAILED","message":"Insufficient CL balance for 2026: 1 available, 2 requested",
   "status":422,"correlationId":"…","timestamp":"…","fieldErrors":[],"details":{"checks":[…]}}
  ```
  Common codes: `VALIDATION_FAILED` (400), `UNAUTHENTICATED`/`SESSION_EXPIRED` (401), `FORBIDDEN` (403), `NOT_FOUND`, `MODULE_DISABLED` (404), `STALE_DATA`, `ALREADY_DECIDED`, `CONFLICT` (409), `ACCOUNT_LOCKED` (423), `POLICY_VALIDATION_FAILED`, `UNSAFE_DESTINATION` (422), `RATE_LIMITED`, `AI_RATE_LIMITED` (429), `INTERNAL_ERROR` (500, never with internals).
- **Pagination**: `?page=0&size=20` (max 100) → `{items, page, size, totalItems, totalPages}`.
- **Concurrency**: mutable resources carry `version`; send it back on update/decision. Submissions accept `Idempotency-Key`.
- **Rate limits**: login 20 attempts / 5 min per IP plus account lockout (5 failures → 15 min); AI requests per user per minute and daily token budget (configurable); connectors per configuration.
- **Dates**: ISO-8601. Leave dates are calendar dates in the organization's timezone.

## Main endpoints

| Area | Endpoints |
|---|---|
| Auth | `POST /auth/login`, `/auth/refresh`, `/auth/logout`, `GET /auth/me`, `POST /auth/change-password` |
| Platform | `GET /platform/navigation`, `/platform/modules`, `POST /platform/modules/{id}/activate|deactivate`, `GET /platform/events/deliveries`, `POST …/{id}/retry`, `GET/PUT /platform/users…` |
| Employees | `GET/POST /employees`, `GET/PUT /employees/{id}`, `POST /employees/{id}/deactivate`, `GET/POST/PUT /departments`; Super Admin only: `GET/POST /hr-appointments` (`employeeId`, `departmentId`, optional `loginEmail`, `password`), `DELETE /hr-appointments/{userId}` |
| Leave | `GET /leave/dashboard`; `POST /leave/requests/preview`; `POST /leave/requests[?draft=true]`; `PUT /leave/requests/{id}`; `POST /leave/requests/{id}/submit|approve|reject|cancel`; `GET /leave/requests/{id}`, `/review`, `/mine`, `?scope=`; `GET /leave/approvals/pending`; combined leave `POST /leave/requests/combined/preview` (omit `parts` for a suggested split) and `POST /leave/requests/combined` (`startDate`, `endDate`, `parts[{leaveTypeId, days}]`, `reason`; all parts or none); documents `POST/GET /leave/requests/{id}/documents…` |
| Balances | `GET /leave/balances/me`, `/{employeeId}`, `/{employeeId}/ledger`, `POST /leave/balances/adjustments`, `GET /leave/balances/reconciliation` |
| Calendar & config | `GET /leave/calendar`, `/leave/holidays`, `/leave/types`, `/leave/staffing`; `/leave/config/types…`, `/policies`, `/holidays`, `/calendar`, `/settings`, `/staffing-rules` |
| Exceptions & policy docs | `GET /leave/exceptions`, `POST /leave/exceptions/detect`, `POST /leave/exceptions/{id}/status`; `/leave/policy-documents…` |
| Reports | `GET /reports`, `GET /reports/{id}?from&to&…`, `GET /reports/{id}/export.csv` |
| AI | `POST /ai/chat`, `GET /ai/status`, `/ai/conversations…`, `GET /ai/actions`, `POST /ai/actions/{id}/confirm|reject`, `POST /ai/approvals/{requestId}/summary`, `POST /ai/exceptions/summary`, `GET /ai/briefing/preview`, `GET/PUT /ai/briefing/subscription`, `GET /ai/config`, `PUT /ai/config/provider`, `PUT /ai/config/features`, `POST /ai/config/test`, `GET /ai/config/models`, `GET /ai/usage` |
| Integrations | `GET /integrations/connector-types`, `GET/POST/PUT/DELETE /integrations…`, `POST /integrations/{id}/test`, `POST /integrations/webhooks/{id}` (HMAC-signed, public) |
| Health | `GET /actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` |

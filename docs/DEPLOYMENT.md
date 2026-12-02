# Deployment

## Topology

`frontend` (nginx, serves the SPA and proxies `/api` same-origin) → `backend` (Spring Boot, port 8080, not published) → `postgres` (volume `pgdata`). Terminate TLS in front of `frontend` (load balancer or reverse proxy) and keep `COOKIE_SECURE=true`.

## Configuration

| Variable | Required | Purpose |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | yes | PostgreSQL 14+ |
| `JWT_SECRET` | yes | base64 HMAC key ≥ 32 bytes (`openssl rand -base64 48`) |
| `SECRETS_MASTER_KEY` | yes | base64 32-byte AES key for stored credentials (`openssl rand -base64 32`). Keep in a secret manager; losing it makes stored keys unreadable |
| `ALLOWED_ORIGINS` | yes | public origin(s) of the UI |
| `COOKIE_SECURE` | — | `true` in production |
| `INTEGRATION_ALLOWED_HOSTS` | — | outbound connector/custom-AI host allowlist (`host`, `*.suffix`) |
| `ACCESS_TOKEN_TTL`, `REFRESH_TOKEN_TTL` | — | ISO-8601 durations (default 15 min / 7 days) |
| `JOBS_ENABLED` | — | run schedulers (event dispatch, accruals, exception detection, notification delivery, briefings) |
| `DEMO_SEED`, `DEMO_PASSWORD` | — | demo data — never in production |
| `AI_DEFAULT_PROVIDER` | — | provider for new organizations (default `GEMINI`) |
| `GEMINI_API_KEY`, `ANTHROPIC_API_KEY` | — | optional bootstrap keys; prefer AI settings (encrypted) |

Production logs are JSON (one object per line) with `correlationId` and `userId`.

## Run with Docker Compose

```bash
cp .env.example .env    # fill in secrets
docker compose up -d --build
docker compose logs -f backend
```

Health: `GET /actuator/health/liveness`, `/actuator/health/readiness` (backend), `GET /healthz` (frontend).

First start creates the schema but no users. Create the first organization and platform administrator with SQL (or run once with `DEMO_SEED=true` in a non-production environment). Example:

```sql
-- password hash: generate with any bcrypt tool, prefix with {bcrypt}
insert into organization(id,name,slug,timezone) values (gen_random_uuid(),'Your Org','your-org','Asia/Kolkata');
insert into app_user(id,organization_id,email,password_hash,display_name)
  select gen_random_uuid(), id, 'admin@your.org', '{bcrypt}$2a$10$…', 'Platform Admin' from organization where slug='your-org';
insert into user_role(user_id, role_code) select id, 'PLATFORM_ADMIN' from app_user where email='admin@your.org';
```

## Multiple instances

Safe to run several backend instances: ledger postings are idempotent and locked, the outbox uses `FOR UPDATE SKIP LOCKED`, module state refreshes every 30 s. In-memory limits (login per-IP, AI per-user rate) are per instance — put a shared limiter at the edge if you need global limits.

## Backup and recovery

- **Backups**: nightly `pg_dump -Fc hrp > hrp-$(date +%F).dump` plus continuous WAL archiving (or your managed database's PITR). Keep `SECRETS_MASTER_KEY` and `JWT_SECRET` backed up separately from database dumps.
- **Restore test** (monthly): `createdb hrp_restore && pg_restore -d hrp_restore hrp-YYYY-MM-DD.dump`, start a backend against it, run `GET /api/v1/leave/balances/reconciliation` (as HR) to confirm ledger integrity.
- **Point-in-time**: restore base backup + WAL to the timestamp before an incident.
- The ledger is append-only, so balances can always be rebuilt from `leave_balance_transaction`.

## Upgrades

1. Back up. 2. Deploy the new images (Flyway applies migrations at startup; migrations are additive). 3. Check `/admin/modules` for `FAILED` modules and the event delivery panel. Rollback = previous images; migrations are written to stay compatible for one release.

## Local development without Docker

`mvn spring-boot:run -Dspring-boot.run.profiles=local` starts an embedded PostgreSQL in `backend/.local-pg` (delete the folder to reset data).

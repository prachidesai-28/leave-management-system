# Setting up the Leave Management System on a new device

This guide gets the project running on another computer (Windows, macOS or Linux) in about 15 minutes.

## 1. Install the tools

| Tool | Version | Check with |
|---|---|---|
| Git | any recent | `git --version` |
| Java (JDK) | 21 (Temurin recommended) | `java -version` |
| Maven | 3.9 or newer | `mvn -v` |
| Node.js | 20 or newer (built with 24) | `node -v` |

No PostgreSQL install is needed for local use: the backend starts its own embedded database. Docker is only needed for the `docker compose` setup in [DEPLOYMENT.md](DEPLOYMENT.md).

## 2. Get the code

Pick one:

- **From GitHub** (if the repository was pushed): `git clone <repository URL> "Leave Management System"`
- **From the bundle file** `leave-management-system.bundle` (full history): `git clone leave-management-system.bundle "Leave Management System"`
- **From the zip** `leave-management-system-source.zip` (latest code, no history): unzip it into a folder.

## 3. Start the backend

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

The first start downloads dependencies (a few minutes), creates the database in `backend/.local-pg`, and fills it with demo data. It is ready when the log shows `Demo data ready`. The API runs on http://localhost:8080.

## 4. Start the web app

In a second terminal:

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173.

## 5. Sign in

All demo accounts use the password `Demo@12345`.

| Account | Role |
|---|---|
| neha.kapoor@nexora.in | Employee (Engineering) |
| arjun.mehta@nexora.in | Reporting manager of neha.kapoor@nexora.in (first approval step) |
| priya.sharma@nexora.in | Department HR for Engineering |
| kavya.nair@nexora.in | Department HR for Customer Success |
| admin@nexora.in | Super Admin |

## 6. Turn on the AI (optional)

API keys are stored encrypted in the local database, which does not move with the code. Enter the key again on the new device:

1. Sign in as **admin@nexora.in** and open **AI settings**.
2. Choose **Google Gemini**, paste your Google AI Studio key, press **Save provider**.
3. Press **Load models**, pick a model (for example `gemini-3.5-flash`), save, then press **Test connection**.

## What does not move with the code

| Item | Where it lives | On the new device |
|---|---|---|
| Local database (requests, users, AI key) | `backend/.local-pg/` | Starts fresh with demo data |
| Build output | `backend/target/`, `frontend/dist/` | Rebuilt automatically |
| Downloaded libraries | `frontend/node_modules/`, `~/.m2` | Downloaded by `npm install` and Maven |
| Secrets for a real server | `.env` (never committed) | Copy `.env.example` to `.env` and fill it in |

## Check that everything works

```bash
cd backend && mvn verify          # 65 backend tests, uses an embedded PostgreSQL
cd frontend && npm run typecheck && npm test && npm run build
```

## Common problems

| Problem | Fix |
|---|---|
| Web app shows "Internal server error" | The backend is not running: start it (step 3). |
| Port 8080 or 5173 already in use | Stop the other program, or change `server.port` / the Vite port. |
| Port 54329 already in use | Another embedded database is running; stop it or set `hrp.embedded-db.port`. |
| AI test says HTTP 404 | The model name is retired; use **Load models** and pick another. |
| `java -version` shows 17 or older | Install JDK 21 and point `JAVA_HOME` to it. |

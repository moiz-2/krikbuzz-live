# Krikbuzz Live

Real-time cricket match centre with ball-by-ball WebSocket streaming, gapless reconnect replay, async AI commentary, over predictions with live leaderboard scoring, rate-limited & moderated fan chat, and grounded match Q&A.

---

## Architecture Overview

```mermaid
flowchart LR
  Browser["Browser / PWA (React + Vite)"] -->|"HTTP 3000 to 80"| Nginx["Frontend Container (Nginx)"]
  Nginx -->|"Static SPA / PWA"| Browser
  Nginx -->|"/api/ proxy"| Backend["Backend (Spring Boot 3.4 / Java 21)"]
  Nginx -->|"/ws Upgrade proxy, 3600s timeout"| Backend
  Backend --> PG["PostgreSQL 16 (Flyway)"]
  Backend <-->|"Redis Pub/Sub + Rate Limit"| Redis["Redis 7"]
  Backend -->|"Async AI when APP_AI_MOCK=false"| Gemini["Gemini API"]
```

- **Backend (`/backend`)**: Java 21, Spring Boot 3.4 (Virtual Threads enabled), PostgreSQL 16 + Flyway, Redis 7 Pub/Sub (`krikbuzz:match:<matchId>`) & Lua sliding-window chat rate limiter, Spring Security + JJWT (`FAN` and `ADMIN` roles).
- **Frontend (`/frontend`)**: React 19, Vite, TypeScript, Tailwind CSS v4, `vite-plugin-pwa`. Production builds leave `VITE_API_BASE_URL` and `VITE_WS_BASE_URL` empty so `/api/*` and `/ws` flow over the same origin via Nginx.
- **Realtime protocol**: Raw Spring `TextWebSocketHandler` mapped to `/ws?matchId=<id>&since=<seq>` (no STOMP, no SockJS). Frame types: `"ball"`, `"commentary"`, `"chat"`, `"leaderboard"`, and `"pong"`. Only `"ball"` frames carry `"seq"` and advance the client replay cursor.
- **Cricket rules**: Overs count legal deliveries only (`6` legal balls = `1` completed over, formatted `"overs.balls"`). Wides and no-balls add runs/extras without incrementing legal ball count. Ball commentary always runs asynchronously and never blocks persistence or WebSocket broadcast.

---

## Architecture Decisions

### 1. Gapless, Duplicate-Free Reconnect Replay
- Every persisted delivery gets a monotonically increasing sequence number (`seq`) enforced by a database `UNIQUE (match_id, seq)` constraint (`uq_balls_match_seq`).
- On reconnect, the client opens `/ws?matchId=<id>&since=<lastBallSeq>`. `MatchWebSocketHub` registers the session **before** querying PostgreSQL for all balls with `seq > since` ordered `ASC`, so live events arriving during replay are buffered in `MatchSessionState` and flushed after replay finishes.
- The client only advances its cursor on `"ball"` frames (ignoring async `"commentary"`, `"chat"`, and `"leaderboard"` frames) and deduplicates incoming `"ball"` frames by `seq` so any overlap at the replay-to-live handoff never creates duplicates or skips a delivery.

### 2. Preventing AI Hallucinations in "Ask the Match"
- `POST /api/matches/:id/ask` never lets the LLM answer from open-ended memory. The backend first aggregates authoritative match statistics directly from PostgreSQL (scorecard, batting/bowling leaders, extras, over summaries) and injects only that structured context into `<MATCH_SNAPSHOT>...</MATCH_SNAPSHOT>` alongside the untrusted `<USER_QUESTION>...</USER_QUESTION>`.
- The system prompt strictly instructs the model to answer solely from the supplied match figures and explicitly refuse when a question asks for data not present in the database.
- Commentary generation runs asynchronously on virtual threads after transaction commit (`BallCommentaryListener` listening to post-commit `BallSavedEvent`). When `APP_AI_MOCK=true`, or on **any** `CommentaryGenerator` / `GeminiGenerateContentClient` failure (blank API key, blank response, timeout/interruption, or any non-2xx HTTP status including `429`), it falls back to deterministic mock commentary so external LLM failures never block ball persistence or WebSocket broadcast.

### 3. What Breaks First at 100,000 Concurrent Fans (and How to Scale It)
- **First bottleneck — Single-node WebSocket memory, file descriptors & fan-out CPU:** One JVM instance hits OS socket limits (`ulimit`), TCP buffer memory, and JSON serialization overhead when pushing to 100k sockets simultaneously.
  - *Mitigation:* Horizontally scale stateless WebSocket gateway instances behind an L4/L7 load balancer, serialize each match frame once per instance (shared payload buffer), and route via Redis Pub/Sub (already wired via `krikbuzz:match:<matchId>`).
- **Second bottleneck — Reconnect thundering herd on PostgreSQL:** After a brief network blip, tens of thousands of reconnecting clients firing `GET/WS ?since=<seq>` queries will saturate PostgreSQL connections.
  - *Mitigation:* Keep a hot ring buffer of recent match deliveries in Redis (e.g., Redis Streams or Sorted Set keyed by `seq`) so replay reads hit memory first and only fall back to PostgreSQL on cold misses.
- **Third bottleneck — Hot-channel Redis Pub/Sub egress:** A single Redis node fanning out every chat and ball event to dozens of WS gateway nodes saturates single-threaded Redis CPU and network I/O.
  - *Mitigation:* Move high-volume fan-out to Redis Cluster Sharded Pub/Sub or Kafka partitioned by `matchId`, and separate critical `"ball"` traffic from bursty `"chat"` traffic.

---

## Repository Layout

| Path | Description |
| --- | --- |
| `backend/` | Spring Boot API, Flyway migrations, raw WebSocket hub, Redis Pub/Sub bridge, Dockerfile |
| `frontend/` | React PWA Match Centre, Nginx reverse proxy config, Dockerfile |
| `scripts/` | Zero-dependency Node.js verification scripts (`load-test.mjs`, `verify-redis-pubsub.mjs`) |
| `docker-compose.yml` | Full stack (`postgres`, `redis`, `backend`, `frontend`) with health-gated startup |
| `AGENTS.md` | Non-negotiable HTTP, WebSocket, auth, and cricket domain contract |

---

## Key API & WebSocket Contract

| Method & Path | Auth | Behavior |
| --- | --- | --- |
| `GET /api/health` | Public | `200 { "status": "ok" }` |
| `POST /api/auth/signup` | Public | `201` creates `FAN` user, returns `{ token, user }` |
| `POST /api/auth/login` | Public | `200` returns `{ token, user }` |
| `GET /api/matches` | Public | `200` list of matches (always includes `"id": "demo"`) |
| `GET /api/matches/:id/balls?since=<seq>` | Public | `200 { "balls": [...] }` ordered by `seq ASC` |
| `POST /api/matches/:id/predictions` | Bearer | Buckets `"0-5"`, `"6-10"`, `"11+"`; locked once over starts; `409` on duplicate; `10`/`3`/`0` pts |
| `GET /api/matches/:id/leaderboard` | Public | `200` ranked users with points for that match |
| `POST /api/matches/:id/chat` | Bearer | `429` over 5 msgs/10s/user; `422` moderated abuse (not saved or broadcast) |
| `POST /api/matches/:id/ask` | Bearer | `200 { "answer": "..." }` grounded strictly in DB stats |
| `POST /api/matches/:id/simulate` | `ADMIN` | `403` for `FAN`; simulates a delivery |
| `WS /ws?matchId=<id>&since=<seq>` | Public / optional token | Replays missed balls (`seq > since`) in order before live frames |

---

## Environment Variables

Copy `.env.example` to `.env` before running the full stack or local backend:

| Variable | Default | Purpose |
| --- | --- | --- |
| `APP_AI_MOCK` | `false` (prod), `true` (tests) | Deterministic mock AI for commentary, moderation, and match Q&A |
| `GEMINI_API_KEY` | empty | Gemini API key used when `APP_AI_MOCK=false` |
| `JWT_SECRET` | required (min 32 bytes) | HS256 signing key for auth tokens |
| `JWT_EXPIRATION_MS` | `86400000` | JWT TTL in milliseconds |
| `ADMIN_EMAIL` | empty | Seeded `ADMIN` account email (must be paired with `ADMIN_PASSWORD`) |
| `ADMIN_PASSWORD` | empty | Seeded `ADMIN` account password |
| `ADMIN_NAME` | `Admin` | Seeded `ADMIN` display name |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | `krikbuzz` | PostgreSQL credentials |
| `POSTGRES_PORT` | `5432` | Host PostgreSQL port (Compose overrides backend container to `postgres:5432`) |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Host Redis endpoint (Compose overrides backend container to `redis:6379`) |
| `APP_SIMULATOR_ENABLED` | `true` | Auto-simulates deliveries on match `"demo"` |
| `APP_SIMULATOR_RATE_MS` | `3000` | Auto-simulator interval in milliseconds |
| `APP_DEMO_OVERS_PER_INNINGS` | `5` | Overs per innings for seeded `"demo"` match |
| `APP_REALTIME_REDIS_ENABLED` | `true` | Enables Redis Pub/Sub cross-instance broadcast |
| `BACKEND_PORT` | `8080` | Host port mapped to backend container `:8080` |
| `FRONTEND_PORT` | `3000` | Host port mapped to Nginx container `:80` |
| `VITE_API_BASE_URL` / `VITE_WS_BASE_URL` | empty | Leave empty to use Vite dev proxy or Nginx same-origin proxy |

---

## Quick Start — Full Stack with Docker

One command boots PostgreSQL 16, Redis 7, Spring Boot backend, and Nginx frontend (with `/api` and `/ws` reverse proxying):

```powershell
Copy-Item .env.example .env
# Edit .env and set JWT_SECRET (32+ chars), ADMIN_EMAIL, ADMIN_PASSWORD, and GEMINI_API_KEY (or APP_AI_MOCK=true)

docker compose up -d --build
```

- Match Centre (Nginx + PWA): `http://localhost:3000`
- Backend API directly: `http://localhost:8080/api/health`
- Stop stack: `docker compose down` (add `-v` to wipe DB/Redis volumes)

---

## Local Development (Windows PowerShell)

Start only PostgreSQL and Redis in Docker:

```powershell
docker compose up -d postgres redis
```

Run the backend (Terminal 1):

```powershell
# Ensure .env values are loaded in your shell session, or set them explicitly:
$env:JWT_SECRET = "replace-with-a-random-secret-at-least-32-chars-long"
$env:ADMIN_EMAIL = "admin@krikbuzz.local"
$env:ADMIN_PASSWORD = "replace-with-a-strong-admin-password"
$env:APP_AI_MOCK = "true"
mvn -f backend/pom.xml spring-boot:run
```

Run the frontend (Terminal 2 — use `npm.cmd` on Windows PowerShell):

```powershell
npm.cmd --prefix frontend install
npm.cmd --prefix frontend run dev
```

Vite serves the app on `http://localhost:5173` and proxies `/api` and `/ws` to `http://localhost:8080`.

---

## Running Tests & Production Build

```powershell
# Backend unit & integration tests (H2 PostgreSQL mode, APP_AI_MOCK=true)
mvn -f backend/pom.xml test

# Frontend typecheck, unit tests, and production bundle
npm.cmd --prefix frontend run typecheck
npm.cmd --prefix frontend test
npm.cmd --prefix frontend run build
```

---

## Phase 8 Verification Scripts

Both scripts require **Node.js 22+** (uses native global `WebSocket` and `fetch` with zero extra npm dependencies). They read defaults from environment variables or root `.env` without printing secrets.

### 1. 50-Client WebSocket Load & Reconnect Replay

Opens 50 concurrent native WebSockets to `/ws?matchId=demo`, broadcasts live balls, disconnects 10 clients, simulates offline balls, reconnects those 10 clients with `?since=<lastBallSeq>`, simulates tail balls for replay-to-live handoff, and asserts strictly ascending gapless `"ball"` sequences with zero duplicates (ignoring async `"commentary"`, `"chat"`, and `"leaderboard"` frames for sequence checks).

Run against a backend started with `APP_SIMULATOR_ENABLED=false` (recommended for clean isolation from auto-simulator traffic) and `APP_AI_MOCK=true`:

```powershell
node scripts/load-test.mjs --url http://localhost:8080 --match-id demo --clients 50 --disconnect 10
```

Useful flags: `--live-balls 10`, `--replay-balls 10`, `--tail-balls 2`, `--interval-ms 80`, `--skip-commentary` (sends static commentary when testing against a live Gemini key).

### 2. Two-Instance Redis Pub/Sub Scaling Check

Package the backend JAR once:

```powershell
mvn -f backend/pom.xml package -DskipTests
```

Start Instance A (`8080`, waits for `/api/health` first to avoid Flyway contention) and Instance B (`8081`) sharing local PostgreSQL + Redis, with `APP_SIMULATOR_ENABLED=false` and `APP_AI_MOCK=true`:

```powershell
node scripts/verify-redis-pubsub.mjs
```

Pass `--build` to run Maven packaging automatically if the JAR is missing, or use `--no-spawn` to test two already-running instances:

```powershell
node scripts/verify-redis-pubsub.mjs --no-spawn --url-a http://localhost:8080 --url-b http://localhost:8081
```

The script connects WebSocket clients to Instance B, writes a prediction, 6 legal deliveries, and a chat message to Instance A, verifies Instance B receives `"ball"`, `"commentary"`, `"chat"`, and `"leaderboard"` frames via Redis Pub/Sub, checks REST consistency on Instance B, and cleanly stops spawned child processes (including on Windows).

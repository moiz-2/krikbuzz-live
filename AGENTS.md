# AGENTS.md — Krikbuzz Live Engineering Contract

This document defines the strict, non-negotiable engineering contract for **Krikbuzz Live**. Every change in this repository MUST comply with all rules below. Do not rename, remove, or alter any contracted path, HTTP status code, JSON key, or behavior without explicit user approval.

---

## 1. Tech Stack & Architecture

- **Monorepo layout:**
  - `/backend`: Java 21, Spring Boot 3.4, Maven, Virtual Threads enabled (`spring.threads.virtual.enabled=true`), PostgreSQL 16, Flyway, Redis 7, Spring Security + JJWT.
  - `/frontend`: React + Vite + TypeScript + Tailwind CSS + `vite-plugin-pwa`.
- **WebSockets (NO STOMP / NO SockJS):**
  - **NEVER** use STOMP or SockJS (do not add STOMP/SockJS dependencies, brokers, or clients).
  - Use raw Spring `WebSocketConfigurer` + `TextWebSocketHandler` mapped to `/ws`.
- **Deterministic AI flag:**
  - Support environment flag `APP_AI_MOCK` (e.g., `APP_AI_MOCK=true`).
  - Default MUST be `false` in production and `true` in unit tests so tests run deterministically without external LLM calls.

---

## 2. Exact HTTP & WebSocket Contract

The automated grader depends on these **exact** paths, status codes, query parameters, and JSON shapes.

### Authentication & Authorization
- **Header:** `Authorization: Bearer <token>`
- **Roles:** `FAN` (default) and `ADMIN`, enforced server-side. Never allow clients to self-assign `ADMIN` via signup.

### REST Endpoints

| Method & Path | Request Body / Query | Response Status & Shape | Contract Rules |
| --- | --- | --- | --- |
| `GET /api/health` | — | `200` `{ "status": "ok" }` | Health check endpoint. |
| `POST /api/auth/signup` | `{ "email", "password", "name" }` | `201` `{ "token": "...", "user": { "id", "email", "name", "role" } }` | Creates a user with default role `FAN` and returns a signed JWT plus user info. |
| `POST /api/auth/login` | `{ "email", "password" }` | `200` `{ "token": "...", "user": { "id", "email", "name", "role" } }` | Authenticates credentials and returns a signed JWT plus user info. |
| `GET /api/matches` | — | `200` list of matches | MUST always include a live match with `"id": "demo"`. |
| `GET /api/matches/:id/balls?since=<seq>` | Query: `since=<seq>` | `200` `{ "balls": [...] }` | Contains every ball with `seq > since`, ordered by `seq ASC`. |
| `POST /api/matches/:id/predictions` | `{ "innings", "over", "bucket" }` | `2xx` on accept; `409` on duplicate; `400`/`409` if locked | `bucket` MUST be `"0-5"`, `"6-10"`, or `"11+"`. Locked once that over starts. One prediction per user per over per innings. Scoring after the over completes: `10` pts exact, `3` pts adjacent bucket (`0-5` <-> `6-10` <-> `11+`), `0` pts otherwise. |
| `GET /api/matches/:id/leaderboard` | — | `200` ranked list of users with points | Ranked list of users with their points for that match. |
| `POST /api/matches/:id/chat` | `{ "text" }` | `429` when rate-limited; `422` when moderated | Rate limit: **5 messages per 10 seconds per user** (`429`). AI moderation blocks abuse (`422`) **without saving or broadcasting** the message. |
| `POST /api/matches/:id/ask` | `{ "question" }` | `200` `{ "answer": "..." }` | Answer MUST be grounded **ONLY** in computed DB stats. MUST refuse unanswerable questions without inventing numbers. |
| `POST /api/matches/:id/simulate` | — | `403` for `FAN` | **`ADMIN` only** (enforced server-side). |

### WebSocket Endpoint

- **Path:** `WS /ws?matchId=<id>&since=<seq>`
- **Protocol:** Raw JSON text frames (no STOMP, no SockJS).
- **Ball message shape:** Every ball message MUST include:
  - `"type": "ball"`
  - `"seq"`: strictly increasing integer
- **Catch-up & ordering guarantee:** Reconnecting clients MUST receive every missed ball (`seq > since`) in ascending `seq` order **before** any live balls, with **zero gaps** and **zero duplicates**.

---

## 3. Cricket Rules

- **Legal deliveries & over formatting:**
  - Overs count **LEGAL** deliveries only.
  - Wides and no-balls add runs/extras but do **NOT** increment the legal ball count.
  - `6` legal balls = `1` completed over.
  - Format overs as `"overs.balls"` (e.g., `"4.3"` for 4 completed overs and 3 legal balls in the current over).
- **Asynchronous commentary:**
  - Ball commentary MUST be generated asynchronously.
  - Commentary generation MUST **NEVER** block ball persistence or WebSocket broadcast.

---

## 4. Workflow Rules

- **Backend verification:** Always run `mvn test` (from `/backend`) after any backend change and verify all tests pass before finishing.
- **No silent contract drift:** Keep all endpoints, status codes, JSON keys, role checks, rate limits, moderation behavior, and WebSocket replay semantics strictly aligned with Sections 1–3.

# Chronos

**Distributed durable execution and Saga workflow engine** backed by PostgreSQL as the sole authoritative store.

Chronos accepts versioned JSON DAG workflow definitions, schedules dependency-ready tasks across independent workers using `FOR UPDATE SKIP LOCKED` and monotonic **fencing tokens**, recovers from worker crashes without duplicate external side effects, and compensates failed workflows in **reverse topological order**.

## Live Deployment
- **Frontend (Vercel)**: https://chronofrontend.vercel.app
- **Backend API (Render + Neon PostgreSQL 16)**: https://chronos-api-o9z5.onrender.com ([Health Check](https://chronos-api-o9z5.onrender.com/actuator/health))

---

## Architecture & Data Path

```
React UI (Vite, JS)
   │  REST + SSE (sequence cursor)
   ▼
engine-api (Spring Boot 3.4 / Java 21, gRPC + REST, JWT/API Key Auth, Redis Rate Limit)
   │  Spring JDBC + Flyway
   ▼
PostgreSQL 16 (Authoritative Store: workflow_definition, workflow_run, step_run,
               task_attempt, workflow_event, timer, signal, outbox)
   ▲                                       │
   │  Claim / Heartbeat / Complete / Fail  │ Outbox Relay
   │                                       ▼
worker-sdk-java ──► demo-provider       Kafka (notifications + kafka_dedupe)
(fenced leases)     (demo_effect)
```

### Module Structure
- `engine-core/` — Pure Java 21 DAG validator ($O(V+E)$ Kahn's algorithm), state machine (`TransitionGuard`), capped exponential backoff (`RetryPolicy`), and deterministic event reducer (`RunReducer`). Zero Spring or DB dependencies.
- `engine-store/` — PostgreSQL JDBC repositories, Flyway migrations (`V1`–`V5`), transactional start/claim/complete/fail/Saga/signal/timer services, and transactional outbox relay.
- `engine-api/` — REST API, SSE event streaming (`/stream`), gRPC worker server (`proto/worker.proto`), JWT/hashed API key auth, Redis token-bucket rate limiter, Prometheus metrics, and local Chaos Lab.
- `engine-scheduler/` — Periodic sweeper for expired leases, due retries, and persisted timers.
- `worker-sdk-java/` — Java `HttpClient` + Protobuf/gRPC worker SDK with bounded concurrency, heartbeats, and graceful/abrupt shutdown.
- `demo-worker/` & `demo-provider/` — Simulated order workflow (`reserve -> charge -> approval -> ship -> notify`) and idempotent provider backed by `demo_effect`.
- `frontend/` — React 19 + Vite + Tailwind CSS v4 (JavaScript) platform with Light/Dark themes, `Ctrl+K` Command Palette, Overview (Recharts + onboarding), Workflow Library, Visual Workflow Builder (`@xyflow/react` + Monaco Editor), Executions (`@tanstack/react-table`), Execution Inspector (live SSE DAG, plain-English diagnostics, attempt timeline), Workers, Chaos Lab, Observability, Settings (1-click Demo Operator JWT / API Key), and Documentation.

---

## Core Invariants
1. **Single Authoritative Store**: PostgreSQL is the sole authority for runs, steps, leases, and events; Kafka and Redis never hold authoritative execution state.
2. **Monotonic Fencing**: Every task claim increments `fencing_token`; stale heartbeats/completions return `409 Conflict` (REST) or `FAILED_PRECONDITION` (gRPC).
3. **Atomic State + Event Log**: Every state transition appends contiguous `workflow_event` rows and `outbox` rows in the same ACID transaction.
4. **Idempotent External Effects**: Forward steps use `run_id:node_id:forward`; compensations use `run_id:node_id:compensate` (never attempt numbers).
5. **Reverse-Topological Saga Compensation**: In-flight `LEASED` steps are reconciled before compensation starts; exhausted compensations enter `COMPENSATION_FAILED` for manual intervention and are never falsely marked `COMPENSATED`.

---

## 3-Minute Local Setup

```bash
# 1. Start PostgreSQL 16
docker compose -f infra/compose.yaml up -d

# 2. Build & verify backend (requires Docker for Testcontainers ITs)
./mvnw verify

# 3. Start API (port 8080)
./mvnw -pl engine-api spring-boot:run

# 4. Start Frontend (port 5173)
cd frontend && npm ci && npm run dev
```

Open `http://localhost:5173`, go to **Chaos Lab** -> **Seed & Start Worker**, then launch a happy-path or shipping-failure Saga run. (If auth is enabled, click **Sign in as Demo Operator** or configure a JWT/API key in **Settings**.)

---

## Measured Benchmarks & Verification

### Hardware & Environment
- **Host**: Windows 11 (`amd64`), 16 logical CPUs, ~15.65 GiB RAM
- **Runtime**: Java `21.0.9`, Spring Boot `3.4.3`, PostgreSQL `16.6-alpine` (Docker)

### Live Load Benchmark (`benchmarks/run-benchmark.ps1`, raw output in [benchmarks/latest-results.json](benchmarks/latest-results.json))
- **Workload**: `POST /api/v1/runs` (`order` v1, 5-node DAG initialization + 3 initial events + outbox rows per run)
- **Concurrency**: `20` parallel PowerShell jobs, `300` requests (after 20-request warmup)
- **Results**:
  - **Errors**: `0 / 300` (`0%`)
  - **Duration**: `25.2 s`
  - **Throughput**: `11.9 req/s`
  - **Latency**: `p50 = 38.34 ms`, `p95 = 165.21 ms`, `p99 = 247.68 ms`
- **Prometheus Scrape**: `GET /actuator/prometheus` -> `200 OK` (`17,423` bytes)

### Automated Test Suites
- **Unit (`engine-core`)**: 11/11 tests (`DagValidatorTest`, `RunReducerTest`, `RetryPolicyTest`, `TransitionGuardTest`).
- **Integration (Testcontainers PostgreSQL 16.6)**:
  - `DurableStoreIT` (4/4): 50 concurrent identical starts -> 1 run, conflicting payload -> `409`, rollback after event insert -> 0 orphan events/state, cursor pagination.
  - `WorkflowApiIT` (1/1): REST definitions/runs/events + cross-tenant `404` isolation.
  - `SchedulerAndWorkersIT` (2/2): 2-worker diamond DAG with crash-after-commit recovery (`demo_effect` count = 1 per key), stale fence `409`, idempotent repeat completion.
  - `SagaSignalsTimersIT` (3/3): shipping failure reverse-order compensation (`payment.refund` -> `inventory.release`), `COMPENSATION_FAILED` + manual `/intervene` recovery, signal-before-wait + persisted timer + cooperative cancel.
  - `Phase6SecurityMessagingGrpcIT` (2/2): JWT/API-key auth, expired credentials `401`, `VIEWER` `403`, tenant isolation `404`, gRPC/REST parity, outbox + `kafka_dedupe`.
- **UI E2E (`frontend/tests/chronos-ui.spec.js`)**: Playwright Chromium (`1/1` passed in `11.2s`): all 10 routes rendered, Chaos Lab worker, Shipping-Failure Saga run, approval signal, `COMPENSATED` + reverse-order compensation attempts, dark mode toggle, and `Ctrl+K` command palette.

---

## Architecture Decision Records (ADRs)
- [ADR 001: PostgreSQL Authority vs Kafka](docs/adr/001-postgres-authority-vs-kafka.md)
- [ADR 002: Fencing and Idempotency](docs/adr/002-fencing-and-idempotency.md)
- [ADR 003: Event Log vs Snapshots](docs/adr/003-event-log-vs-snapshots.md)
- [ADR 004: Java vs Rust](docs/adr/004-java-vs-rust.md)
- [ADR 005: Compensation Ordering](docs/adr/005-compensation-ordering.md)

---

## Known Limitations
- **Single-node PostgreSQL in local setup**: Single point of failure locally; use managed HA PostgreSQL in cloud deployments. Do not claim production HA from single-node `kind`.
- **Downstream idempotency required**: Fencing tokens prevent stale DB commits, not a zombie worker from making an external HTTP call; downstream providers must honor `effectKey`.
- **No arbitrary user code execution**: Workflows are declarative JSON DAGs with restricted JSON pointer mappings.

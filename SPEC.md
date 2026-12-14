# CHRONOS
Distributed durable execution and Saga workflow engine
# Agent execution contract
Use this specification as the repository's SPEC.md. Implement exactly one phase at a time. Before editing, inspect existing files, list planned changes and dependencies, and identify conflicts. Do not overwrite working code or silently change architecture. Create a branch per phase. After implementation, run the phase's tests and record commands, actual output, limitations and changed files in docs/progress.md. Stop at a failed acceptance gate; diagnose rather than disabling tests. Never fabricate benchmark numbers, model results, deployment URLs or screenshots. Do not purchase cloud resources, expose services publicly, upload private data or commit secrets without explicit approval. Use synthetic fixtures and local services by default. Ask for approval before GPU rental or external paid API calls.
# Development environment
Use Windows with WSL2 Ubuntu, Docker Desktop WSL integration, Git and VS Code or Antigravity. Keep repositories inside the Linux filesystem for faster file operations. Check available RAM, disk, CPU and Docker resources before starting. Use .env.example with placeholders; ignore .env, credentials, model weights and generated datasets. Pin compatible dependencies and container versions after a smoke test; record versions in docs/environment.md. Use JavaScript, not TypeScript, for frontend source. All commands in this document are intended for WSL unless noted. Commands referencing scripts or Make targets are contracts to implement, not pre-existing files.

# 01 | Product brief and scope
Build a developer-facing service that accepts versioned JSON DAG definitions and executes registered activities across independent workers. The signature demo is a simulated order workflow: reserve stock, charge a mock payment provider, approve manually, ship, notify; inject a worker crash after a payment commits but before acknowledgement, recover without duplicate charges, then inject a shipping failure and compensate successful activities. No real payment integration. Core product: durable state, dependency scheduling, at-least-once task delivery, fenced leases, idempotent effects, retries, compensation, signals and an execution inspector.
MVP excludes arbitrary user code execution, cross-region consensus, exactly-once external delivery, distributed transactions across services, and full Temporal compatibility. Advanced scope adds Kafka, gRPC, Redis rate limiting, multi-tenancy and Kubernetes only after correctness. Replay means rebuilding state from recorded events and reusing recorded results, not executing arbitrary deterministic Java workflow code.
# 02 | Architecture and technology decisions
Java 21, Spring Boot, Maven wrapper, Spring JDBC, Flyway, PostgreSQL, JUnit 5, Testcontainers. React with Vite, JavaScript, HTML and CSS. Use PostgreSQL as the sole authoritative store; Redis is never the authority for leases or execution state. Start with REST worker polling, then add gRPC transport; Kafka delivers outbox notifications, not authoritative task state. OpenTelemetry, Prometheus, Grafana; Docker Compose first, kind Kubernetes later. Use Java HttpClient for worker SDK, Python SDK optional.
Data path: React -> API -> transactional workflow service -> PostgreSQL run/event/task tables -> scheduler -> worker claim API -> worker -> mock external service -> completion API. Outbox relay -> Kafka -> notification consumer -> SSE/WebSocket UI. Metrics and traces flow to observability stack. Separate API, scheduler and worker processes but share engine library; use a modular monolith initially.
# 03 | Repository contract
```
chronos/
  pom.xml
  mvnw
  engine-core/       # DAG, state machine, retry policy
  engine-store/      # JDBC repositories, Flyway
  engine-api/        # REST, auth, SSE
  engine-scheduler/  # ready tasks, leases, timers
  worker-sdk-java/   # activity registration, polling
  demo-worker/       # mock order activities
  demo-provider/     # idempotent payment/inventory
  frontend/         # React + Vite
  infra/compose.yaml
  infra/k8s/
  proto/worker.proto
  benchmarks/
  docs/adr/
  docs/progress.md
  .github/workflows/ci.yml
  Makefile
  SPEC.md
```
Dependency rule: core has no Spring or database dependency; store depends on core; API and scheduler depend on store; SDK depends only on transport contracts. No circular modules.
# 04 | Functional requirements
FR01 register immutable workflow definitions with name and version; reject unknown dependencies, cycles, duplicate node IDs, missing handlers and invalid retry policies. FR02 start a run with input and tenant-scoped idempotency key. FR03 schedule only when all dependencies succeed; parallel branches allowed. FR04 workers claim supported activity types, heartbeat and submit result or failure. FR05 expired leases become eligible for retry, stale completions rejected. FR06 retry transient errors with capped exponential backoff and jitter; permanent failures initiate compensation. FR07 persist timers and manual signals. FR08 cancel runs cooperatively; distinguish cancellation from successful rollback. FR09 expose run timeline, task attempts, logs and metrics. FR10 support dead-letter/manual intervention for exhausted compensation. FR11 replay event history without side effects. FR12 isolate tenants and audit privileged operations.
# 05 | Persistence model
Use UUID identifiers, timestamptz in UTC, JSONB payloads with size limits, foreign keys and explicit indexes. Include tenant_id in tenant-owned records and enforce ownership in all joins.
- workflow_definition: id, tenant_id, name, version, graph_json, created_at; unique tenant/name/version.
- workflow_run: id, tenant_id, definition_id, status, input_json, output_json, next_event_seq, created_at, updated_at, version; unique tenant/start_key; store request hash to reject conflicting reuse.
- step_run: id, run_id, node_id, status, attempt, max_attempts, available_at, lease_until, lease_owner, fencing_token, result_json, error_code, effect_key; unique run/node; index status/available_at/priority.
- task_attempt: id, step_id, attempt_no, fence, worker_id, started_at, ended_at, outcome, error_json; unique step/attempt_no.
- workflow_event: run_id, seq, type, payload_json, occurred_at; primary key run/seq; append-only.
- timer: id, run_id, node_id, due_at, fired_at; index due_at for pending.
- signal: id, run_id, signal_name, dedupe_key, payload, received_at; unique run/dedupe_key.
- outbox: id, run_id, event_seq, topic, payload, created_at, published_at, lease_until; unique run/event_seq/topic.
- worker: id, supported_types, last_seen_at, metadata.
- tenant, user_account, api_key, audit_event: hashed credentials, roles and audit metadata.
- demo_effect: effect_key primary key, request_hash, response_json, created_at; stored atomically with simulated provider balance/inventory changes.
# 06 | State machines and invariants
Run states: PENDING -> RUNNING -> SUCCEEDED; RUNNING -> COMPENSATING -> COMPENSATED or COMPENSATION_FAILED; RUNNING -> FAILED if no compensable effects; RUNNING -> CANCEL_REQUESTED -> CANCELLED or COMPENSATING. Terminal states cannot be reopened; manual retry creates an explicit recovery action or new run. Step states: BLOCKED -> READY -> LEASED -> SUCCEEDED; LEASED -> RETRY_WAIT -> READY; LEASED -> FAILED; successful compensable steps -> COMPENSATING -> COMPENSATED or COMPENSATION_FAILED. WAITING_SIGNAL and WAITING_TIMER are persisted scheduler-managed states.
Invariants: one current fence per step; no stale worker can commit; each event sequence is unique and contiguous per run; state change and event append are one transaction; successors never run before prerequisites; terminal runs cannot schedule forward work; compensation runs in reverse topological order of confirmed effects. Unknown external outcome must be reconciled before compensation. Never assume a lease prevents a zombie worker from calling an external API.
# 07 | Scheduling and transaction algorithms
Validate DAG with Kahn's algorithm O(V+E); reject cycles. Store immutable definition version per run. Scheduler scans due tasks in small batches, using FOR UPDATE SKIP LOCKED for queue-like contention. Use database time for expiry. Claim transaction selects READY tasks by priority and available_at, increments fencing_token and attempt, assigns owner and lease_until, inserts attempt and event, commits before returning work. Lock run then step consistently for transitions; avoid deadlocks by using one documented lock order and retrying serialization/deadlock failures. Never hold a DB transaction during network calls.
Completion checks run/step ownership, fence and current state; expired or stale fence returns 409. Repeat completion with same fence and identical result returns prior receipt. In one transaction store result, append event, update successor readiness, create outbox record. Scheduler sweeper detects expired leases, records attempt outcome, schedules retry or terminal failure. Heartbeat extends lease only for matching active fence. Use stable effect key run_id:node_id:forward, separate compensation key; never include attempt number. Provider atomically stores effect receipt and business update, returning same receipt on retries.
Retry delay = min(cap, base * 2^(attempt-1)) with bounded jitter, persisted as available_at. Start with 30-second leases, 10-second heartbeats, 1-second scheduler tick, 3 attempts, 1-second base and 60-second cap; configurable and tested with fake clock. Rebuild run projection by folding events in sequence; compare to persisted snapshot.
# 08 | Workflow definition example
```
{
 "name":"order", "version":1,
 "nodes":[
  {"id":"reserve","type":"inventory.reserve",
   "dependsOn":[],"compensate":"inventory.release"},
  {"id":"charge","type":"payment.charge",
   "dependsOn":["reserve"],"compensate":"payment.refund"},
  {"id":"approval","type":"signal.wait",
   "dependsOn":["charge"],"signal":"approve"},
  {"id":"ship","type":"shipping.create",
   "dependsOn":["approval"]},
  {"id":"notify","type":"email.send",
   "dependsOn":["ship"]}
 ]
}
```
Define JSON Schema with allowed node types, timeout, retry policy, priority and input mapping. Use a restricted JSON pointer mapping, never evaluate arbitrary expressions. Demo shipping failure occurs before shipment side effect; irreversible actions need explicit manual reconciliation.
# 09 | API and transport contract
POST /api/v1/definitions -> 201 definition ID/version; POST /api/v1/runs with Idempotency-Key -> 202 run ID; GET /api/v1/runs?status=&cursor=&limit= -> paginated runs; GET /api/v1/runs/{id} -> state and steps; GET /api/v1/runs/{id}/events?afterSeq= -> ordered history; POST /api/v1/runs/{id}/signals -> 202; POST /api/v1/runs/{id}/cancel -> 202; GET /api/v1/runs/{id}/stream -> SSE events with sequence cursor.
POST /internal/v1/tasks/claim {workerId,types,maxTasks} -> list of stepId, runId, input, fence, leaseUntil, effectKey; POST /internal/v1/tasks/{id}/heartbeat {fence}; POST /internal/v1/tasks/{id}/complete {fence,result}; POST /internal/v1/tasks/{id}/fail {fence,errorCode,retryable}. Use 400 invalid payload, 401 unauthenticated, 403 unauthorized, 404 unknown or inaccessible resource, 409 conflicting state, 429 rate limit. Error envelope: code, message, requestId, details. gRPC mirrors worker operations using protobuf; deadline and status mappings tested.
# 10 | Frontend specification
Pages: overview (active runs, throughput, failure count, p95 duration); definitions (JSON editor, validation errors, DAG preview); runs (filters, cursor pagination); run detail (DAG colored by state, attempt timeline, input/output inspector, signal/cancel actions); workers (heartbeat and supported types); chaos lab (local-only controlled crash demo); settings (API keys and roles). Use React Flow or SVG for DAG, accessible keyboard controls, responsive layouts, explicit loading/empty/error states. SSE reconnect uses last event sequence; fetch missing events then resume. Never expose secrets or full sensitive payloads in logs.
# 11 | Phase 0 - Bootstrap (2 days)
Implement Maven modules, Java 21 toolchain, Docker Compose PostgreSQL, Flyway baseline, React shell, health endpoints, Make targets up/down/test/demo. Add CI for Maven verify and frontend npm ci/build. Commands: ./mvnw verify; docker compose -f infra/compose.yaml up -d; cd frontend && npm ci && npm run build. Gate: clean checkout builds; health reports DB connectivity; no credentials tracked. Commit phase-0.
# 12 | Phase 1 - Workflow core (4-5 days)
Implement immutable graph records, schema validation, Kahn topological sort, state transition table, retry policy, event types and pure reducer. Write unit tests for cycles, diamond DAG, unknown dependencies, invalid transitions, retry cap, deterministic replay. Deliver core classes WorkflowDefinition, DagValidator, RunReducer, RetryPolicy, TransitionGuard. Gate: unit tests pass and event replay produces identical state for a seeded event stream.
# 13 | Phase 2 - Durable store and REST (5-6 days)
Implement migrations, JDBC repositories, transactional start service, event append, idempotency hash, list/detail endpoints and integration tests with real PostgreSQL Testcontainers. Use optimistic version or row locks consistently. Test concurrent starts with same key, conflicting payload, rollback after event insert, restart persistence. Gate: 50 simultaneous identical start requests yield one run; failed transaction leaves neither orphan event nor state.
# 14 | Phase 3 - Scheduler and workers (5-7 days)
Implement claim, heartbeat, completion, failure, lease sweeper, bounded worker executor and demo handlers. Add retry/backoff and worker shutdown handling. Test concurrent claims, expired lease, stale fence, repeated completion, worker crash before and after provider commit. Gate: two workers execute diamond DAG; kill one worker; remaining worker resumes; provider effect count remains one per key.
# 15 | Phase 4 - Saga, signals and timers (5-7 days)
Implement compensation planner, separate compensation attempts, persisted signal and timer handlers, cancellation and manual intervention. Stop scheduling forward steps on failure, reconcile in-flight effects before compensating. Test parallel branches, duplicate signals, signal-before-wait, timer after restart, failed compensation and cancellation races. Gate: shipping failure produces refund and inventory release once; failed refund is visible and never falsely marked compensated.
# 16 | Phase 5 - UI and demo (4-5 days)
Implement all core pages, graph state colors, timeline, SSE reconnect and local demo controls. Add Playwright smoke tests and accessibility checks. Gate: from UI create run, approve, observe completion and inspect attempts; refresh browser and see persisted state; show failure and compensation.
# 17 | Phase 6 - Messaging, gRPC and security (5-7 days)
Add transactional outbox relay with retry and duplicate-tolerant Kafka consumer; use event ID dedupe. Kafka unavailable must not block authoritative workflow progress. Add gRPC worker transport, Redis token bucket rate limiting, JWT/API key authentication and roles. Tenant-scoped SQL and optional RLS with non-owner app role; verify no cross-tenant access. Gate: Kafka outage/recovery, duplicate event, REST/gRPC parity, expired credentials, tenant isolation tests pass.
# 18 | Phase 7 - Reliability, deployment and benchmarks (5-7 days)
Add metrics, traces, Grafana dashboard, structured logs, k6 scripts and chaos scripts. Docker images run non-root; Kubernetes manifests include readiness/liveness, resource requests, secrets references, graceful shutdown and persistent PostgreSQL strategy. Use kind locally; managed DB recommended for cloud. Gate: repeatable load test and crash test, raw outputs saved, README contains actual results and hardware. Do not claim production HA from single-node kind.
# 19 | Test matrix and benchmark protocol
Unit: DAG, retry, reducer, transitions. Integration: PostgreSQL locks, transactions, migrations, provider idempotency, outbox, Kafka dedupe. Concurrency: simultaneous claim, stale completion, duplicate start, signal race. E2E: happy path, worker kill, DB restart, failed compensation, cancellation. Security: cross-tenant read/write, invalid JWT, oversized payload, log redaction. Load: warm up 60 seconds, run 5 minutes each at 10/50/100 concurrent clients, repeat 3 times, record p50/p95/p99, throughput, error rate, DB CPU and connection usage. Report workload and durability settings. Chaos: kill worker before effect, after effect before ack, after completion; verify effect receipts and event history. Target zero duplicate simulated effects under tested failures, not universal exactly-once.
# 20 | Operations and security
Bound task payloads and queue size; enforce per-tenant quotas; use prepared SQL, CORS allowlist, TLS outside localhost, hashed API keys and role checks. Restrict chaos endpoints to local demo profile. Use correlation IDs runId/stepId/attempt; avoid high-cardinality metric labels. Backup database and test restore; migrations forward-compatible; define recovery procedure for stuck runs and failed compensations. Document limitations: database single point of failure in local setup, downstream idempotency requirement, no arbitrary code sandbox, no guaranteed external exactly-once.
# 21 | Portfolio delivery
README: problem, architecture, 3-minute setup, demo GIF, measured benchmarks, invariants, limitations. ADRs: Postgres authority vs Kafka, fencing and idempotency, event log vs snapshots, Java vs Rust, compensation ordering. Record 3-5 minute demo showing worker crash and compensation. Resume bullet template: Built a Java distributed workflow engine with [measured throughput] and [measured recovery], using fenced leases, durable state and idempotent Saga compensation. Replace placeholders only with verified data.
# 22 | Reference documentation
PostgreSQL locking: https://www.postgresql.org/docs/current/sql-select.html
Temporal replay concepts: https://docs.temporal.io/workflow-definition
Spring Boot: https://docs.spring.io/spring-boot/
Kafka: https://kafka.apache.org/documentation/
OpenTelemetry: https://opentelemetry.io/docs/
Testcontainers: https://java.testcontainers.org/

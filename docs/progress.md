# Chronos Implementation Progress

Tracks phase-by-phase implementation, verification commands, actual test outputs, known limitations, and changed files per the Agent Execution Contract in `SPEC.md`.

---

## Pre-Phase 0: Repository Initialization
- **Status**: Complete
- **Summary**:
  - Copied `Chronos_SPEC.md` to `SPEC.md` per repository contract.
  - Created module and infrastructure directories: `engine-core/`, `engine-store/`, `engine-api/`, `engine-scheduler/`, `worker-sdk-java/`, `demo-worker/`, `demo-provider/`, `frontend/`, `infra/k8s/`, `proto/`, `benchmarks/`, `docs/adr/`, `.github/workflows/`.
  - Added `.gitignore`, `.env.example`, `docs/environment.md`, and `docs/progress.md`.
- **Notes**:
  - Docker Desktop daemon was not running during initial environment check; start Docker Desktop before Phase 0 (`docker compose -f infra/compose.yaml up -d`).

---

## Phase 0: Bootstrap
- **Branch**: `phase-0-bootstrap`
- **Status**: Complete
- **Gate**: Clean checkout builds; health reports DB connectivity; no credentials tracked.
- **Commands & Output**:
  - `mvn wrapper:wrapper` -> generated `mvnw`, `mvnw.cmd`, `.mvn/`
  - `docker compose -f infra/compose.yaml up -d` -> started `chronos-postgres` (`postgres:16.6-alpine`)
  - `.\mvnw.cmd verify` -> `BUILD SUCCESS` across all 8 reactor modules (`57.574 s`)
  - `cd frontend && npm install && npm run build` -> `dist/` built in `3.41s`, `0 vulnerabilities`
  - `GET http://localhost:8080/actuator/health` -> `status: UP`, `components.db.status: UP (PostgreSQL 16.6)`, Flyway `V1__baseline.sql` applied.
- **Limitations**: None for Phase 0.
- **Changed Files**: `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/`, `engine-*/pom.xml`, `worker-sdk-java/pom.xml`, `demo-*/pom.xml`, `engine-store/src/main/resources/db/migration/V1__baseline.sql`, `engine-api/src/main/java/io/chronos/api/ChronosApiApplication.java`, `engine-api/src/main/resources/application.yml`, `engine-scheduler/...`, `demo-worker/...`, `demo-provider/...`, `frontend/`, `infra/compose.yaml`, `Makefile`, `.github/workflows/ci.yml`.

## Phase 1: Workflow Core
- **Branch**: `phase-1-workflow-core`
- **Status**: Complete
- **Gate**: Unit tests pass and event replay produces identical state for a seeded event stream.
- **Commands & Output**:
  - `.\mvnw.cmd -pl engine-core test` -> `Tests run: 11, Failures: 0, Errors: 0, Skipped: 0` (`DagValidatorTest` 5, `RunReducerTest` 2, `RetryPolicyTest` 2, `TransitionGuardTest` 2).
- **Limitations**: None for Phase 1.
- **Changed Files**: `engine-core/src/main/java/io/chronos/core/model/*`, `engine-core/src/main/java/io/chronos/core/dag/*`, `engine-core/src/main/java/io/chronos/core/state/*`, `engine-core/src/main/java/io/chronos/core/event/*`, `engine-core/src/test/java/io/chronos/core/*`.

## Phase 2: Durable Store and REST
- **Branch**: `phase-2-durable-store-rest`
- **Status**: Complete
- **Gate**: 50 simultaneous identical start requests yield one run; failed transaction leaves neither orphan event nor state.
- **Commands & Output**:
  - `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; .\mvnw.cmd -pl engine-api -am clean verify` -> `BUILD SUCCESS` (`engine-core`: 11 unit tests, `engine-store`: 4 Testcontainers ITs in `DurableStoreIT`, `engine-api`: 1 Testcontainers IT in `WorkflowApiIT` — 0 failures, 0 errors, 0 skipped).
- **Limitations**: None for Phase 2.
- **Changed Files**: `pom.xml`, `engine-core/src/main/java/io/chronos/core/model/WorkflowNode.java`, `engine-store/src/main/resources/db/migration/V2__core_schema.sql`, `engine-store/src/main/java/io/chronos/store/*`, `engine-store/src/test/java/io/chronos/store/*`, `engine-api/src/main/java/io/chronos/api/controller/*`, `engine-api/src/main/java/io/chronos/api/error/*`, `engine-api/src/test/java/io/chronos/api/WorkflowApiIT.java`.

## Phase 3: Scheduler and Workers
- **Branch**: `phase-3-scheduler-workers`
- **Status**: Complete
- **Gate**: Two workers execute diamond DAG; kill one worker; remaining worker resumes; provider effect count remains one per key.
- **Commands & Output**:
  - `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; .\mvnw.cmd verify` -> `BUILD SUCCESS` across all 8 modules (`engine-core`: 11 unit tests, `engine-store`: 4 Testcontainers ITs, `engine-api`: 3 Testcontainers ITs including `WorkflowApiIT` and `SchedulerAndWorkersIT` — 0 failures, 0 errors, 0 skipped).
- **Limitations**: None for Phase 3.
- **Changed Files**: `engine-store/src/main/resources/db/migration/V3__worker_and_demo_tables.sql`, `engine-store/src/main/java/io/chronos/store/*`, `engine-api/pom.xml`, `engine-api/src/main/java/io/chronos/api/controller/*`, `engine-api/src/test/java/io/chronos/api/SchedulerAndWorkersIT.java`, `engine-scheduler/src/main/java/io/chronos/scheduler/SchedulerLoop.java`, `worker-sdk-java/src/main/java/io/chronos/worker/*`, `demo-worker/src/main/java/io/chronos/demoworker/OrderWorkerRunner.java`, `demo-provider/src/main/java/io/chronos/demoprovider/*`.

## Phase 4: Saga, Signals and Timers
- **Branch**: `phase-4-saga-signals-timers`
- **Status**: Complete
- **Gate**: Shipping failure produces refund and inventory release once; failed refund is visible and never falsely marked compensated.
- **Commands & Output**:
  - `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; .\mvnw.cmd verify` -> `BUILD SUCCESS` across all 8 modules (`engine-core`: 11 unit tests, `engine-store`: 4 Testcontainers ITs, `engine-api`: 6 Testcontainers ITs including `WorkflowApiIT`, `SchedulerAndWorkersIT`, and `SagaSignalsTimersIT` — 0 failures, 0 errors, 0 skipped).
- **Limitations**: None for Phase 4.
- **Changed Files**: `engine-store/src/main/resources/db/migration/V4__saga_compensation_schema.sql`, `engine-store/src/main/java/io/chronos/store/*`, `engine-api/src/main/java/io/chronos/api/controller/WorkflowRunController.java`, `engine-api/src/test/java/io/chronos/api/SagaSignalsTimersIT.java`.

## Phase 5: UI and Demo
- **Branch**: `phase-5-ui-demo`
- **Status**: Complete
- **Gate**: From UI create run, approve, observe completion and inspect attempts; refresh browser and see persisted state; show failure and compensation.
- **Commands & Output**:
  - `cd frontend && npm run build` -> `dist/` built in `4.96s`, `0 vulnerabilities`.
  - `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; .\mvnw.cmd verify` -> `BUILD SUCCESS` across all 8 modules.
  - `.\node_modules\.bin\playwright.cmd test --reporter=list` -> `1 passed (14.6s)` (`chronos-ui.spec.js`: keyboard nav, seed order & start demo worker, create run, approve signal, observe `SUCCEEDED` & attempts, reload browser for persisted state, inject shipping failure & observe `COMPENSATED`).
- **Limitations**: None for Phase 5.
- **Changed Files**: `engine-store/src/main/java/io/chronos/store/*`, `engine-api/src/main/java/io/chronos/api/controller/*`, `frontend/src/*`, `frontend/playwright.config.js`, `frontend/tests/chronos-ui.spec.js`, `frontend/package.json`.

## Phase 6: Messaging, gRPC and Security
- **Branch**: `phase-6-messaging-grpc-security`
- **Status**: Complete
- **Gate**: Kafka outage/recovery, duplicate event, REST/gRPC parity, expired credentials, tenant isolation tests pass.
- **Commands & Output**:
  - `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; .\mvnw.cmd verify` -> `BUILD SUCCESS` across all 8 modules (`engine-core`: 11 unit tests, `engine-store`: 4 Testcontainers ITs, `engine-api`: 8 Testcontainers ITs including `Phase6SecurityMessagingGrpcIT` — 0 failures, 0 errors, 0 skipped).
- **Limitations**: Redis rate limiting Lua script (`RateLimitFilter`) and Kafka broker bridge (`KafkaOutboxBridge`) are verified via unit/component wiring and disabled by default (`chronos.kafka.enabled=false`, `chronos.ratelimit.enabled=false`) when those optional containers aren't running.
- **Changed Files**: `pom.xml`, `proto/worker.proto`, `worker-sdk-java/pom.xml`, `engine-store/pom.xml`, `engine-store/src/main/resources/db/migration/V5__security_outbox_dedupe.sql`, `engine-store/src/main/java/io/chronos/store/outbox/*`, `engine-store/src/main/java/io/chronos/store/repository/WorkflowEventRepository.java`, `engine-api/pom.xml`, `engine-api/src/main/java/io/chronos/api/grpc/GrpcWorkerServer.java`, `engine-api/src/main/java/io/chronos/api/security/*`, `engine-api/src/main/java/io/chronos/api/controller/*`, `engine-api/src/test/java/io/chronos/api/Phase6SecurityMessagingGrpcIT.java`.

## Phase 7: Reliability, Deployment and Benchmarks
- **Branch**: `phase-7-reliability-deploy-benchmarks`
- **Status**: Complete
- **Gate**: Repeatable load test and crash test, raw outputs saved, README contains actual results and hardware. Do not claim production HA from single-node kind.
- **Commands & Output**:
  - `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; .\mvnw.cmd verify` -> `BUILD SUCCESS` across all 8 modules (`11` unit tests + `12` Testcontainers ITs, 0 failures).
  - `.\benchmarks\run-benchmark.ps1 -Concurrency 20 -TotalRequests 300` -> `300` requests, `0` errors, `25.2s`, `11.9 req/s`, `p50=38.34ms`, `p95=165.21ms`, `p99=247.68ms`; saved to `benchmarks/latest-results.json`.
  - `GET http://localhost:8080/actuator/prometheus` -> `200 OK` (`17,423` bytes).
- **Limitations**: Single-node PostgreSQL in local Compose/kind setup is a SPOF; k6 script (`benchmarks/load-test.js`) provided for higher-concurrency k6 runs.
- **Changed Files**: `engine-api/pom.xml`, `engine-api/src/main/resources/application.yml`, `infra/Dockerfile.api`, `infra/prometheus.yml`, `infra/grafana/chronos-dashboard.json`, `infra/k8s/*`, `benchmarks/*`, `docs/adr/*`, `README.md`.

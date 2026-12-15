# ADR 002: Fencing Tokens and Downstream Idempotency

## Status
Accepted

## Context
Distributed workers can pause (GC, network partition, crash) after claiming a task and later attempt to commit a stale completion or invoke a downstream provider.

## Decision
1. Each claim atomically increments a monotonic `fencing_token` per step in PostgreSQL.
2. Heartbeats, completions, and failures validate `fencing_token` and `lease_until`; stale fences return `409 Conflict` (REST) or `FAILED_PRECONDITION` (gRPC).
3. Downstream side effects use a stable `effectKey = run_id:node_id:forward` (never including attempt number) and a separate `run_id:node_id:compensate` key.

## Consequences
- Zombie workers cannot corrupt workflow state.
- Downstream providers must implement idempotent effect receipts (`demo_effect`) because leases alone cannot prevent a zombie worker from calling an external HTTP endpoint.

# ADR 003: Append-Only Event Log vs Mutable Snapshots

## Status
Accepted

## Context
Execution inspection, auditability, and deterministic replay require knowing the exact sequence of transitions a workflow run underwent.

## Decision
Maintain both:
1. An append-only `workflow_event` table with contiguous per-run `seq` numbers written in the same transaction as state mutations.
2. Current-state projection tables (`workflow_run`, `step_run`) for low-latency scheduling and queries, plus a pure `RunReducer` that reconstructs `RunProjection` deterministically from `workflow_event`.

## Consequences
- Fast `FOR UPDATE SKIP LOCKED` scheduling without replaying events on every tick.
- Full audit trail, SSE sequence-cursor resume, and deterministic replay verification.

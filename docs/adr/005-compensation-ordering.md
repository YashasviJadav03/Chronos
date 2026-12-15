# ADR 005: Reverse-Topological Saga Compensation Ordering

## Status
Accepted

## Context
When a downstream step fails permanently or a run is cancelled after side effects have committed, compensating actions must undo confirmed effects safely.

## Decision
1. Stop scheduling forward steps immediately upon permanent failure or cancellation.
2. Reconcile any in-flight `LEASED` steps before starting compensation.
3. Execute compensations sequentially in **reverse topological order** of confirmed `SUCCEEDED` compensable steps, using separate `task_attempt` records (`is_compensation = true`) and separate `compensation_effect_key`.
4. Exhausted compensation retries transition to `COMPENSATION_FAILED` for manual intervention — never falsely marking `COMPENSATED`.

## Consequences
- Guarantees `payment.refund` completes before `inventory.release` in the order workflow.
- Prevents masking partial rollback failures.

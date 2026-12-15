# ADR 001: PostgreSQL as Sole Authoritative Store vs Kafka

## Status
Accepted

## Context
Workflow state transitions, task leases, idempotency keys, and append-only event logs require strict transactional consistency. Using both a database and a message broker as dual authorities risks split-brain and lost updates.

## Decision
PostgreSQL is the sole authoritative store for workflow runs, step states, leases, timers, signals, and events. Kafka is used strictly as an asynchronous notification transport fed by a transactional `outbox` table. Kafka unavailability never blocks workflow progress.

## Consequences
- Single source of truth with ACID transactions and `FOR UPDATE SKIP LOCKED` queue semantics.
- Outbox relay retries safely and consumers deduplicate by `(run_id, seq)`.
- Single-node PostgreSQL is a single point of failure in local setups; production requires managed HA PostgreSQL.

-- Chronos Phase 2 Core Persistence Schema

CREATE TABLE workflow_definition (
    id          UUID PRIMARY KEY,
    tenant_id   UUID NOT NULL,
    name        TEXT NOT NULL,
    version     INT NOT NULL CHECK (version >= 1),
    graph_json  JSONB NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflow_def_tenant_name_ver UNIQUE (tenant_id, name, version)
);

CREATE TABLE workflow_run (
    id              UUID PRIMARY KEY,
    tenant_id       UUID NOT NULL,
    definition_id   UUID NOT NULL REFERENCES workflow_definition(id),
    status          TEXT NOT NULL,
    start_key       TEXT NOT NULL,
    request_hash    TEXT NOT NULL,
    input_json      JSONB NOT NULL,
    output_json     JSONB,
    next_event_seq  BIGINT NOT NULL DEFAULT 1,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_workflow_run_tenant_start_key UNIQUE (tenant_id, start_key)
);

CREATE INDEX idx_workflow_run_list
    ON workflow_run (tenant_id, status, created_at DESC, id DESC);

CREATE TABLE step_run (
    id              UUID PRIMARY KEY,
    run_id          UUID NOT NULL REFERENCES workflow_run(id) ON DELETE CASCADE,
    node_id         TEXT NOT NULL,
    status          TEXT NOT NULL,
    attempt         INT NOT NULL DEFAULT 0,
    max_attempts    INT NOT NULL DEFAULT 3,
    priority        INT NOT NULL DEFAULT 0,
    available_at    TIMESTAMPTZ,
    lease_until     TIMESTAMPTZ,
    lease_owner     TEXT,
    fencing_token   BIGINT NOT NULL DEFAULT 0,
    result_json     JSONB,
    error_code      TEXT,
    effect_key      TEXT NOT NULL,
    CONSTRAINT uq_step_run_node UNIQUE (run_id, node_id)
);

CREATE INDEX idx_step_run_schedulable
    ON step_run (status, available_at, priority DESC);

CREATE TABLE task_attempt (
    id          UUID PRIMARY KEY,
    step_id     UUID NOT NULL REFERENCES step_run(id) ON DELETE CASCADE,
    attempt_no  INT NOT NULL,
    fence       BIGINT NOT NULL,
    worker_id   TEXT NOT NULL,
    started_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    ended_at    TIMESTAMPTZ,
    outcome     TEXT,
    error_json  JSONB,
    CONSTRAINT uq_task_attempt_step_no UNIQUE (step_id, attempt_no)
);

CREATE TABLE workflow_event (
    run_id       UUID NOT NULL REFERENCES workflow_run(id) ON DELETE CASCADE,
    seq          BIGINT NOT NULL,
    type         TEXT NOT NULL,
    node_id      TEXT,
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    occurred_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (run_id, seq)
);

CREATE TABLE timer (
    id       UUID PRIMARY KEY,
    run_id   UUID NOT NULL REFERENCES workflow_run(id) ON DELETE CASCADE,
    node_id  TEXT NOT NULL,
    due_at   TIMESTAMPTZ NOT NULL,
    fired_at TIMESTAMPTZ
);

CREATE INDEX idx_timer_pending_due
    ON timer (due_at)
    WHERE fired_at IS NULL;

CREATE TABLE signal (
    id           UUID PRIMARY KEY,
    run_id       UUID NOT NULL REFERENCES workflow_run(id) ON DELETE CASCADE,
    signal_name  TEXT NOT NULL,
    dedupe_key   TEXT NOT NULL,
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    received_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_signal_run_dedupe UNIQUE (run_id, dedupe_key)
);

CREATE TABLE outbox (
    id           UUID PRIMARY KEY,
    run_id       UUID NOT NULL REFERENCES workflow_run(id) ON DELETE CASCADE,
    event_seq    BIGINT NOT NULL,
    topic        TEXT NOT NULL,
    payload_json JSONB NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    lease_until  TIMESTAMPTZ,
    CONSTRAINT uq_outbox_run_seq_topic UNIQUE (run_id, event_seq, topic)
);

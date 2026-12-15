-- Chronos Phase 3: Worker registry, step node_type, and demo_effect idempotency store

ALTER TABLE step_run
    ADD COLUMN IF NOT EXISTS node_type TEXT NOT NULL DEFAULT '';

CREATE TABLE IF NOT EXISTS worker (
    id              TEXT PRIMARY KEY,
    supported_types JSONB NOT NULL DEFAULT '[]'::jsonb,
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    metadata        JSONB NOT NULL DEFAULT '{}'::jsonb
);

CREATE TABLE IF NOT EXISTS demo_effect (
    effect_key    TEXT PRIMARY KEY,
    request_hash  TEXT NOT NULL,
    response_json JSONB NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS demo_account_balance (
    account_id TEXT PRIMARY KEY,
    balance    BIGINT NOT NULL
);

INSERT INTO demo_account_balance (account_id, balance)
VALUES ('merchant', 0), ('customer-1', 10000)
ON CONFLICT (account_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS demo_inventory (
    sku      TEXT PRIMARY KEY,
    reserved INT NOT NULL DEFAULT 0,
    available INT NOT NULL DEFAULT 100
);

INSERT INTO demo_inventory (sku, reserved, available)
VALUES ('SKU-1', 0, 100)
ON CONFLICT (sku) DO NOTHING;

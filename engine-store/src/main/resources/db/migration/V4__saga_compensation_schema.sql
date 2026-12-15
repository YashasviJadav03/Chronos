-- Chronos Phase 4: Saga compensation, separate compensation attempts, signals and timers

ALTER TABLE step_run
    ADD COLUMN IF NOT EXISTS compensate_type TEXT,
    ADD COLUMN IF NOT EXISTS compensation_order INT,
    ADD COLUMN IF NOT EXISTS compensation_effect_key TEXT;

ALTER TABLE task_attempt
    ADD COLUMN IF NOT EXISTS is_compensation BOOLEAN NOT NULL DEFAULT false;

ALTER TABLE task_attempt
    DROP CONSTRAINT IF EXISTS uq_task_attempt_step_no;

ALTER TABLE task_attempt
    ADD CONSTRAINT uq_task_attempt_step_comp_no UNIQUE (step_id, is_compensation, attempt_no);

CREATE INDEX IF NOT EXISTS idx_step_run_compensating
    ON step_run (run_id, compensation_order DESC)
    WHERE status = 'COMPENSATING';

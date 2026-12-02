CREATE TABLE scaling_operation (
    operation_id uuid PRIMARY KEY,
    plan_id uuid NOT NULL CONSTRAINT uq_execution_plan UNIQUE,
    workload_id uuid NOT NULL,
    delivery_owner uuid NOT NULL,
    plan_snapshot text NOT NULL,
    target_replicas int NOT NULL CHECK (target_replicas > 0),
    status varchar(255) NOT NULL,
    stage varchar(255) NOT NULL,
    reason varchar(255),
    observed_desired int,
    observed_ready int,
    created_at numeric(30,9) NOT NULL,
    completed_at numeric(30,9),
    start_event text,
    terminal_event text,
    publication varchar(255) NOT NULL CHECK (publication IN ('NOT_SENT', 'UNCERTAIN', 'CONFIRMED')),
    CONSTRAINT execution_observation CHECK (
        (observed_desired IS NULL AND observed_ready IS NULL) OR
        (observed_desired IS NOT NULL AND observed_ready IS NOT NULL
            AND observed_desired >= 0 AND observed_ready >= 0)
    ),
    CONSTRAINT execution_stage CHECK (
        (stage = 'RESERVED' AND start_event IS NULL) OR
        (stage IN ('START_ATTEMPTED', 'MUTATION_INTENT') AND start_event IS NOT NULL)
    ),
    CONSTRAINT execution_status CHECK (
        (status = 'ACTIVE' AND reason IS NULL AND completed_at IS NULL AND terminal_event IS NULL
            AND publication = 'NOT_SENT') OR
        (status = 'FAILED' AND reason IS NOT NULL AND completed_at IS NOT NULL AND terminal_event IS NOT NULL) OR
        (status = 'COMPLETED' AND stage = 'MUTATION_INTENT' AND reason IS NULL AND completed_at IS NOT NULL
            AND terminal_event IS NOT NULL AND observed_desired IS NOT NULL AND observed_ready IS NOT NULL
            AND observed_desired = target_replicas AND observed_ready = target_replicas)
    )
);

CREATE UNIQUE INDEX uq_execution_active_workload ON scaling_operation (workload_id) WHERE status = 'ACTIVE';
CREATE INDEX execution_workload_lookup_idx ON scaling_operation (workload_id, created_at);
CREATE INDEX execution_workload_cooldown_idx ON scaling_operation (workload_id, status, completed_at DESC);

CREATE TABLE execution_forecast_snapshot (
    forecast_id uuid PRIMARY KEY,
    snapshot text NOT NULL
);

CREATE TABLE execution_event_receipt (
    event_id uuid PRIMARY KEY,
    plan_id uuid NOT NULL REFERENCES scaling_operation (plan_id),
    envelope text NOT NULL
);

CREATE INDEX execution_receipt_plan_idx ON execution_event_receipt (plan_id);

CREATE TABLE resource_plan (
    plan_id uuid PRIMARY KEY,
    forecast_id uuid NOT NULL UNIQUE,
    correlation_id uuid NOT NULL,
    workload_id uuid NOT NULL,
    snapshot text NOT NULL,
    publication_event text,
    started_outcome text,
    terminal_outcome text,
    operation_id uuid,
    status varchar(255) NOT NULL,
    publication_state varchar(255) NOT NULL,
    reason varchar(255),
    created_at numeric(30,9) NOT NULL,
    expires_at numeric(30,9),
    completed_at numeric(30,9),
    CONSTRAINT plan_publication_state CHECK (publication_state IN ('NOT_SENT', 'UNCERTAIN', 'CONFIRMED')),
    CONSTRAINT plan_lifecycle CHECK (
        (status IN ('REJECTED', 'NO_ACTION') AND expires_at IS NULL AND publication_event IS NULL
           AND publication_state = 'NOT_SENT' AND completed_at IS NOT NULL AND reason IS NOT NULL)
        OR
        (expires_at IS NOT NULL AND publication_event IS NOT NULL AND (
            (status = 'PLANNED' AND completed_at IS NULL AND reason IS NULL)
            OR (status = 'EXPIRED' AND publication_state = 'NOT_SENT' AND completed_at >= expires_at
                AND completed_at IS NOT NULL AND reason IS NOT NULL AND reason = 'PLAN_EXPIRED')
            OR (status = 'EXECUTING' AND publication_state <> 'NOT_SENT' AND completed_at IS NULL
                AND reason IS NULL AND operation_id IS NOT NULL AND started_outcome IS NOT NULL)
            OR (status IN ('COMPLETED', 'FAILED') AND publication_state <> 'NOT_SENT' AND completed_at IS NOT NULL
                AND operation_id IS NOT NULL AND terminal_outcome IS NOT NULL
                AND ((status = 'COMPLETED' AND reason IS NULL) OR (status = 'FAILED' AND reason IS NOT NULL)))
        ))
    )
);

CREATE INDEX plan_correlation_created_idx ON resource_plan (correlation_id, created_at);
CREATE INDEX plan_workload_created_idx ON resource_plan (workload_id, created_at);
CREATE INDEX plan_workload_cooldown_idx ON resource_plan (workload_id, status, completed_at DESC);

CREATE TABLE planning_event_receipt (
    event_id uuid PRIMARY KEY,
    plan_id uuid NOT NULL REFERENCES resource_plan (plan_id),
    envelope text NOT NULL
);

CREATE INDEX planning_receipt_plan_idx ON planning_event_receipt (plan_id);

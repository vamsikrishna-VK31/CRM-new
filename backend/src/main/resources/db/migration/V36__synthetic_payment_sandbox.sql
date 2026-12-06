CREATE TABLE crm_payment_sandbox_run (
    request_id VARCHAR(36) PRIMARY KEY,
    scenario VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    synthetic_event_id VARCHAR(48) NOT NULL,
    expected_amount NUMERIC(19,2) NOT NULL,
    reported_amount NUMERIC(19,2) NOT NULL,
    matched_amount NUMERIC(19,2) NOT NULL,
    events_seen INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    requested_by VARCHAR(80) NOT NULL,
    CONSTRAINT ck_payment_sandbox_bounds CHECK (
        events_seen IN (1,2) AND expected_amount > 0 AND reported_amount > 0
        AND matched_amount BETWEEN 0 AND expected_amount
    )
);
CREATE INDEX ix_payment_sandbox_recent ON crm_payment_sandbox_run (created_at, request_id);

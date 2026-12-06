CREATE TABLE crm_notification_sandbox_delivery (
    request_id UUID PRIMARY KEY,
    channel VARCHAR(5) NOT NULL CHECK (channel IN ('EMAIL','SMS')),
    scenario VARCHAR(12) NOT NULL CHECK (scenario IN ('DELIVER','RETRY_ONCE','SUPPRESS')),
    status VARCHAR(24) NOT NULL,
    attempts INTEGER NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    requested_by VARCHAR(80) NOT NULL,
    last_attempt_by VARCHAR(80),
    CONSTRAINT chk_notification_sandbox_result CHECK (
        (scenario = 'DELIVER' AND status = 'SIMULATED_DELIVERED' AND attempts = 1 AND last_attempt_by IS NOT NULL) OR
        (scenario = 'RETRY_ONCE' AND last_attempt_by IS NOT NULL AND
            ((status = 'RETRY_PENDING' AND attempts = 1) OR (status = 'SIMULATED_DELIVERED' AND attempts = 2))) OR
        (scenario = 'SUPPRESS' AND status = 'SUPPRESSED' AND attempts = 0 AND last_attempt_by IS NULL)
    ),
    CONSTRAINT chk_notification_sandbox_time CHECK (updated_at >= created_at)
);
CREATE INDEX ix_notification_sandbox_recent ON crm_notification_sandbox_delivery (created_at, request_id);

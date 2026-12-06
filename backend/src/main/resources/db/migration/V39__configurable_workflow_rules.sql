CREATE TABLE crm_workflow_rule (
    rule_type VARCHAR(24) PRIMARY KEY,
    enabled BOOLEAN NOT NULL,
    advance_days INTEGER NOT NULL CHECK (advance_days BETWEEN 0 AND 14),
    revision BIGINT NOT NULL CHECK (revision > 0),
    changed_by VARCHAR(120) NOT NULL,
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CHECK (rule_type IN ('TASK_DUE', 'LEAD_FOLLOWUP', 'NEW_CUSTOMER', 'NEW_ORDER')),
    CHECK (rule_type IN ('TASK_DUE', 'LEAD_FOLLOWUP') OR advance_days = 0)
);

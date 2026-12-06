CREATE TABLE crm_collection_followup (
  invoice_id BIGINT PRIMARY KEY REFERENCES crm_invoice(id),
  version BIGINT NOT NULL,
  assignee VARCHAR(80),
  next_action_date DATE,
  status VARCHAR(32) NOT NULL,
  note VARCHAR(2000),
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
  updated_by VARCHAR(120) NOT NULL,
  CONSTRAINT ck_collection_followup_status CHECK (status IN ('OPEN','CONTACTED','PROMISE_TO_PAY','DISPUTED'))
);
CREATE INDEX ix_collection_followup_action_date ON crm_collection_followup(next_action_date);

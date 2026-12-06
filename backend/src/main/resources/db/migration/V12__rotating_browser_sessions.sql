CREATE TABLE crm_auth_session (
  id VARCHAR(36) PRIMARY KEY,
  username VARCHAR(80) NOT NULL,
  account_version BIGINT NOT NULL,
  refresh_hash VARCHAR(64) NOT NULL,
  previous_hash VARCHAR(64),
  expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
  rotated_at TIMESTAMP WITH TIME ZONE NOT NULL,
  revoked_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX ix_crm_auth_session_expiry ON crm_auth_session(expires_at);

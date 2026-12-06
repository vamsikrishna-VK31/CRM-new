ALTER TABLE crm_account ADD COLUMN security_revision BIGINT NOT NULL DEFAULT 0;
CREATE TABLE crm_account_protection (
  account_id BIGINT PRIMARY KEY REFERENCES crm_account(id),
  reset_hash VARCHAR(64),
  reset_expires TIMESTAMP WITH TIME ZONE,
  reset_version BIGINT,
  authenticator_secret VARCHAR(128),
  last_step BIGINT,
  pending_secret VARCHAR(128),
  pending_expires TIMESTAMP WITH TIME ZONE,
  pending_version BIGINT,
  CHECK ((reset_hash IS NULL AND reset_expires IS NULL AND reset_version IS NULL)
      OR (reset_hash IS NOT NULL AND reset_expires IS NOT NULL AND reset_version IS NOT NULL)),
  CHECK ((pending_secret IS NULL AND pending_expires IS NULL AND pending_version IS NULL)
      OR (pending_secret IS NOT NULL AND pending_expires IS NOT NULL AND pending_version IS NOT NULL)),
  CHECK ((authenticator_secret IS NULL AND last_step IS NULL)
      OR (authenticator_secret IS NOT NULL AND last_step IS NOT NULL))
);

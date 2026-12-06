CREATE TABLE crm_order_remainder_close (
  order_id BIGINT PRIMARY KEY REFERENCES crm_order(id),
  reviewed_version BIGINT NOT NULL CHECK (reviewed_version >= 0),
  reason VARCHAR(500) NOT NULL CHECK (CHAR_LENGTH(TRIM(reason)) > 0),
  closed_at TIMESTAMP WITH TIME ZONE NOT NULL,
  closed_by VARCHAR(120) NOT NULL
);
ALTER TABLE crm_order_line ADD CONSTRAINT uq_crm_order_line_parent UNIQUE (order_id, id);
CREATE TABLE crm_order_remainder_close_line (
  order_line_id BIGINT PRIMARY KEY,
  order_id BIGINT NOT NULL REFERENCES crm_order_remainder_close(order_id),
  quantity BIGINT NOT NULL CHECK (quantity BETWEEN 1 AND 1000000000),
  discount NUMERIC(19,2) NOT NULL CHECK (discount >= 0),
  subtotal NUMERIC(19,2) NOT NULL CHECK (subtotal >= 0),
  tax NUMERIC(19,2) NOT NULL CHECK (tax >= 0),
  FOREIGN KEY (order_id, order_line_id) REFERENCES crm_order_line(order_id, id)
);
CREATE INDEX ix_order_remainder_close_line ON crm_order_remainder_close_line(order_id);

ALTER TABLE crm_invoice ADD COLUMN seller_name VARCHAR(180);
ALTER TABLE crm_invoice ADD COLUMN seller_address VARCHAR(255);
ALTER TABLE crm_invoice ADD COLUMN buyer_name VARCHAR(180);
ALTER TABLE crm_invoice ADD COLUMN buyer_address VARCHAR(255);
ALTER TABLE crm_invoice ADD COLUMN document_details_captured BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE crm_invoice_line ADD COLUMN item_name VARCHAR(180);
ALTER TABLE crm_invoice_line ADD COLUMN item_sku VARCHAR(80);
ALTER TABLE crm_invoice_line ADD COLUMN billed_unit_price NUMERIC(19,2);
ALTER TABLE crm_invoice_line ADD COLUMN billed_discount NUMERIC(19,2);

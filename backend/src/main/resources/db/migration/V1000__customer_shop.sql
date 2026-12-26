CREATE TABLE crm_shop_listing (
    product_id bigint PRIMARY KEY REFERENCES crm_product(id) ON DELETE CASCADE
);
CREATE TABLE crm_shop_order (
    id uuid PRIMARY KEY,
    placed_at timestamp with time zone NOT NULL,
    customer_name varchar(100) NOT NULL,
    phone varchar(20) NOT NULL,
    snapshot text NOT NULL,
    reviewed boolean NOT NULL
);
CREATE INDEX crm_shop_inbox ON crm_shop_order (reviewed, placed_at DESC);

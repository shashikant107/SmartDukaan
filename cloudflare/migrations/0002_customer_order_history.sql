-- Run once against the existing smart-dukaan-db D1 database.
-- Adds Firebase customer ownership to existing and future orders.
ALTER TABLE sd_orders ADD COLUMN customer_uid TEXT;

CREATE INDEX IF NOT EXISTS idx_sd_orders_customer_history
  ON sd_orders (shop_id, customer_uid, created_at DESC);

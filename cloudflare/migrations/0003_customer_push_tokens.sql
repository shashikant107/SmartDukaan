CREATE TABLE IF NOT EXISTS sd_customer_push_tokens (
  shop_id TEXT NOT NULL,
  customer_uid TEXT NOT NULL,
  token TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (shop_id, customer_uid, token)
);

CREATE INDEX IF NOT EXISTS idx_sd_customer_push_tokens_customer
  ON sd_customer_push_tokens (shop_id, customer_uid);

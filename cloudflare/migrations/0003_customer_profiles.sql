-- Customer profile details for signed-in storefront customers.
CREATE TABLE IF NOT EXISTS sd_customer_profiles (
  customer_uid TEXT PRIMARY KEY,
  customer_name TEXT NOT NULL,
  customer_phone TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);

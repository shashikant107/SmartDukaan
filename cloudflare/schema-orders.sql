-- Smart Dukaan online ordering tables.
-- Separate sd_ names avoid collisions with any earlier experimental tables.
CREATE TABLE IF NOT EXISTS sd_shops (
  shop_id TEXT PRIMARY KEY,
  shop_name TEXT NOT NULL DEFAULT 'Smart Dukaan Shop',
  is_published INTEGER NOT NULL DEFAULT 1 CHECK (is_published IN (0, 1)),
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS sd_products (
  shop_id TEXT NOT NULL,
  product_id TEXT NOT NULL,
  name TEXT NOT NULL,
  category TEXT NOT NULL DEFAULT '',
  selling_price REAL NOT NULL CHECK (selling_price >= 0),
  stock INTEGER NOT NULL DEFAULT 0 CHECK (stock >= 0),
  is_available INTEGER NOT NULL DEFAULT 1 CHECK (is_available IN (0, 1)),
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (shop_id, product_id),
  FOREIGN KEY (shop_id) REFERENCES sd_shops(shop_id)
);

CREATE INDEX IF NOT EXISTS idx_sd_products_shop_available
  ON sd_products (shop_id, is_available, name);

CREATE TABLE IF NOT EXISTS sd_orders (
  order_id TEXT PRIMARY KEY,
  shop_id TEXT NOT NULL,
  customer_name TEXT NOT NULL,
  customer_phone TEXT NOT NULL,
  customer_uid TEXT,
  items_json TEXT NOT NULL,
  total_amount REAL NOT NULL CHECK (total_amount >= 0),
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending','accepted','rejected','ready','collected')),
  stock_deduction_token TEXT,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  FOREIGN KEY (shop_id) REFERENCES sd_shops(shop_id)
);

CREATE INDEX IF NOT EXISTS idx_sd_orders_shop_status_created
  ON sd_orders (shop_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_sd_orders_customer_history
  ON sd_orders (shop_id, customer_uid, created_at DESC);

CREATE TABLE IF NOT EXISTS sd_order_items (
  order_id TEXT NOT NULL,
  shop_id TEXT NOT NULL,
  product_id TEXT NOT NULL,
  product_name TEXT NOT NULL,
  quantity INTEGER NOT NULL CHECK (quantity > 0),
  unit_price REAL NOT NULL CHECK (unit_price >= 0),
  PRIMARY KEY (order_id, product_id),
  FOREIGN KEY (order_id) REFERENCES sd_orders(order_id)
);

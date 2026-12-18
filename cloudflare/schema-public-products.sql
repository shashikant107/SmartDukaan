-- Smart Dukaan public storefront catalog.
-- Safe to run more than once. Contains only customer-visible product fields.
CREATE TABLE IF NOT EXISTS public_products (
  shop_id TEXT NOT NULL,
  product_id TEXT NOT NULL,
  name TEXT NOT NULL,
  category TEXT NOT NULL DEFAULT '',
  selling_price REAL NOT NULL CHECK (selling_price >= 0),
  stock INTEGER NOT NULL DEFAULT 0 CHECK (stock >= 0),
  is_available INTEGER NOT NULL DEFAULT 1 CHECK (is_available IN (0, 1)),
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (shop_id, product_id)
);

CREATE INDEX IF NOT EXISTS idx_public_products_shop_available
  ON public_products (shop_id, is_available, name);

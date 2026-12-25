ALTER TABLE inventory.stock_items
    ADD COLUMN seeded_at TIMESTAMPTZ NOT NULL DEFAULT now();

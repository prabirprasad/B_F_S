-- Demo seed data for the public Render storefront and reservation path.
-- These rows are intentionally small and are safe to re-apply.
INSERT INTO inventory.stores (store_id, name, lat, lng)
VALUES ('store-1', 'Blinkut Central Store', 12.9716, 77.5946)
ON CONFLICT (store_id) DO NOTHING;

INSERT INTO inventory.stock_items (store_id, product_id, on_hand, reserved, available, version, updated_at, seeded_at)
VALUES
 ('store-1','sku-avocado-01',24,0,24,1,now(),now()),
 ('store-1','sku-milk-01',32,0,32,1,now(),now()),
 ('store-1','sku-apple-01',18,0,18,1,now(),now()),
 ('store-1','sku-bread-01',15,0,15,1,now(),now()),
 ('store-1','sku-coffee-01',12,0,12,1,now(),now()),
 ('store-1','sku-cookie-01',21,0,21,1,now(),now()),
 ('store-1','sku-cheese-01',9,0,9,1,now(),now()),
 ('store-1','sku-orange-01',27,0,27,1,now(),now())
ON CONFLICT (store_id, product_id) DO NOTHING;

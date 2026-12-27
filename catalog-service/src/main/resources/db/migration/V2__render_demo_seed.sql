-- Initial read-model rows for the public Render demo catalogue.
INSERT INTO catalog.products (product_id, name, price)
VALUES
 ('sku-avocado-01','Fresh Avocado',12900),
 ('sku-milk-01','Farm Fresh Milk',6800),
 ('sku-apple-01','Royal Gala Apples',14900),
 ('sku-bread-01','Whole Wheat Bread',5500),
 ('sku-coffee-01','Classic Filter Coffee',18900),
 ('sku-cookie-01','Choco Chip Cookies',9900),
 ('sku-cheese-01','Creamy Cheese Slices',11500),
 ('sku-orange-01','Nagpur Oranges',7900)
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO catalog.store_products (store_id, product_id, available, reserved, version)
VALUES
 ('store-1','sku-avocado-01',24,0,1),
 ('store-1','sku-milk-01',32,0,1),
 ('store-1','sku-apple-01',18,0,1),
 ('store-1','sku-bread-01',15,0,1),
 ('store-1','sku-coffee-01',12,0,1),
 ('store-1','sku-cookie-01',21,0,1),
 ('store-1','sku-cheese-01',9,0,1),
 ('store-1','sku-orange-01',27,0,1)
ON CONFLICT (store_id, product_id) DO NOTHING;

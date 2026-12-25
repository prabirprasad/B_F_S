# Bonus

## Nearest store

`GET /api/products/{productId}/nearest?lat=&lng=` ranks stores by distance. Availability comes from inventory, not the catalog cache.

`POST /api/cart/reserve-nearest` with `{ "product_id", "qty", "lat", "lng" }` reserves from the nearest store that still has stock. The existing `POST /api/cart/reserve` contract is unchanged.

## Restock suggestions

`GET /internal/inventory/restock-suggestions?windowMinutes=60` uses confirmed reservation velocity since the last eval seed and current available stock. It needs `X-Internal-Token`.

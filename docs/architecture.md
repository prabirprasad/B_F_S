# Architecture

Blinkut is a set of Spring Boot services plus a JavaScript storefront.

## Data plane

| Store | Role |
| --- | --- |
| PostgreSQL | System of record. Each service owns a schema. |
| Redis | Cache, rate limits, waiting room. Never the stock ledger. |
| Redpanda | Kafka-compatible event log. Per-product order and replay. |

A database is required. Reservations, TTL recovery, orders, idempotency keys, and the outbox must survive restarts.

## Current runtime

```
Client
  -> inventory-service :8080
       -> PostgreSQL schema inventory
       -> outbox relay
            -> Redpanda topic inventory.events.v1
                 -> catalog-service :8082
                      -> PostgreSQL schema catalog
                      -> Redis cache
  -> checkout-service :8081
       -> PostgreSQL schema checkout
       -> inventory hold / confirm / release
       -> payment-mock :8083
            -> signed webhook back to checkout
       -> outbox relay
            -> Redpanda topic checkout.orders.v1
```

Public paths served now:

- `GET /api/stores/{storeId}/products` on catalog `:8082`
- `POST /api/eval/setup` on inventory `:8080`
- `POST /api/cart/reserve` on inventory `:8080`
- `POST /api/checkout` on checkout `:8081`
- `GET /api/orders/{id}` on checkout `:8081`
- `POST /api/payments/webhook` on checkout `:8081`

Internal paths:

- `GET /internal/reservations/{id}`
- `POST /internal/reservations/{id}/hold`
- `POST /internal/reservations/{id}/confirm`
- `POST /internal/reservations/{id}/release`
- `POST /internal/payments`
- `POST /internal/payments/{id}/refund`
- `GET /internal/outbox`
- `POST /internal/outbox/replay`

## Ownership

- Inventory is the only writer of `available` / `reserved` / `on_hand`.
- Catalog projects inventory events into `catalog.store_products`. It never decrements stock.
- Checkout owns orders and asks inventory to hold, confirm, or release. It never decrements stock itself.
- Payment mock owns payment intents and webhook delivery.
- Redis is a catalog cache. A stale cache can show old stock; reserve still hits Inventory.

## Catalog reads

`GET /api/stores/{storeId}/products` reads Redis, then the catalog Postgres read model. It does not call Inventory. If the consumer is unhealthy, products are still returned with `stock_status=APPROXIMATE`.

Cache keys are invalidated after the projection transaction commits. A short TTL limits the damage of a missed invalidation. Concurrent misses for the same store share one database load.

## Lock order

Every stock mutation locks `inventory.stock_items` first, then reservation rows. That keeps eval reset, reserve, confirm, release, and TTL expiry from deadlocking.

## Outbox

Stock changes and `inventory.outbox` inserts share one transaction. The relay is the only publisher:

1. Take `pg_try_advisory_xact_lock` so one instance publishes at a time.
2. Read unpublished rows in `id` order.
3. Publish to `inventory.events.v1` keyed by `storeId:productId`.
4. Mark `published_at` only after the broker ack.

If the process crashes after the ack and before the mark, the row is republished. Consumers drop duplicates by `eventId`. Reserve still succeeds when Redpanda is down; events wait in PostgreSQL.

`POST /internal/outbox/replay` republishes the outbox in id order so a consumer can rebuild.

Checkout uses the same outbox rule for `checkout.orders.v1`, keyed by `orderId`.

## Checkout saga

1. Look up `Idempotency-Key`. A retry returns the stored order.
2. Insert `PENDING_PAYMENT` uniquely on the key and on `reservation_id`.
3. Hold the reservation, then create a payment intent.
4. A signed success webhook confirms inventory and marks the order `CONFIRMED`.
5. Failure or the 120s timeout releases inventory and marks the order `FAILED`.
6. A success webhook after failure refunds the payment and does not confirm stock.

Webhook verification uses the raw body, HMAC-SHA256, and a timestamp skew window.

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
```

Public paths served now:

- `POST /api/eval/setup`
- `POST /api/cart/reserve`

Internal paths:

- `POST /internal/reservations/{id}/hold`
- `POST /internal/reservations/{id}/confirm`
- `POST /internal/reservations/{id}/release`
- `GET /internal/outbox`
- `POST /internal/outbox/replay`

## Ownership

- Inventory is the only writer of `available` / `reserved` / `on_hand`.
- Catalog will project inventory events. It will never decrement stock.
- Checkout will own orders and ask inventory to hold, confirm, or release.
- Redis may hint that a product is sold out. PostgreSQL still decides.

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

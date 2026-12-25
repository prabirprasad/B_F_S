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
  -> gateway :8084
       -> catalog-service :8082
       -> inventory-service :8080
       -> checkout-service :8081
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
                 -> notification-worker :8085
                      -> PostgreSQL schema notify
                      -> notify.dlq.v1 after repeated send failures
            -> Redpanda topic inventory.events.v1
                 -> notification-worker :8085
```

Public paths are served by the gateway on `:8084` and forwarded to the owning service:

- `GET /api/stores/{storeId}/products` -> catalog `:8082`
- `POST /api/eval/setup` -> inventory `:8080`
- `POST /api/cart/reserve` -> inventory `:8080`
- `GET /api/products/{productId}/nearest` -> inventory `:8080`
- `POST /api/cart/reserve-nearest` -> inventory `:8080`
- `POST /api/checkout` -> checkout `:8081`
- `GET /api/orders/{id}` -> checkout `:8081`
- `POST /api/payments/webhook` -> checkout `:8081`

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
- Gateway owns admission control. It does not own stock.
- Notification worker owns delivery attempts. It never changes stock or orders.
- Redis is a catalog cache plus gateway rate limits and waiting room. A stale cache can show old stock; reserve still hits Inventory.

## Gateway spike protection

The gateway validates Bearer tokens, rate-limits per user and IP, and puts flash-product reserves in a Redis waiting room. Callers who are not admitted get `429` and `Retry-After`. Inventory and checkout calls use bulkheads and timeouts. If those backends stall, reserve and checkout shed with `429` while catalog reads still go to the catalog service. A cached `available=0` hint can return `409` without taking the inventory row lock, but only while catalog stock is `FRESH`. Outbox lag or Hikari pool waiters also shed writes.

## Catalog reads

`GET /api/stores/{storeId}/products` reads Redis, then the catalog Postgres read model. It does not call Inventory. If the consumer is unhealthy or Kafka `records-lag-max` is above zero, products are still returned with `stock_status=APPROXIMATE`.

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

1. Look up `Idempotency-Key`. A retry returns the stored order. The same key cannot be reused for a different reservation.
2. Insert `PENDING_PAYMENT` uniquely on the key and on `reservation_id`.
3. Hold the reservation, then create a payment intent.
4. A signed success webhook confirms inventory and marks the order `CONFIRMED`.
5. Failure or the 120s timeout releases inventory and marks the order `FAILED`.
6. A success webhook after failure refunds the payment and does not confirm stock.

The payment mock may drop a webhook. A success webhook keeps retrying until checkout accepts it, so a paid order is not left without confirm or refund. A failed webhook may stop after `PAYMENT_MAX_WEBHOOK_ATTEMPTS`; checkout still times the order out.

Webhook verification uses the raw body, HMAC-SHA256, and a timestamp skew window.

## Notifications

The worker consumes `checkout.orders.v1` and TTL releases plus sold-out events from `inventory.events.v1`. Each shopper event inserts a `notify.notifications` row keyed by `eventId`, sends a log stub, then marks the event processed. A duplicate delivery does not send twice. Transient failures retry. After `NOTIFY_MAX_ATTEMPTS` the original envelope is published to `notify.dlq.v1` and the row is marked `DEAD`. Checkout stays up if the worker is down; the consumer catches up from Kafka when it returns.

`POST /internal/notifications/dlq/replay` retries every dead notification.

## Observability

JSON logs carry `correlationId` from the gateway through checkout, inventory, the payment webhook, and the notification worker. Prometheus scrapes `/actuator/prometheus`. Grafana shows reserve `409`/`429`, checkout latency, webhook failures, outbox lag, catalog lag, and the oversell gauge. Details are in [`observability.md`](observability.md).

## Load test

k6 seeds stock through `POST /api/eval/setup`, hammers reserve and checkout, waits for payment webhooks, and asserts confirmed units stay within seeded stock and `blinkut_oversell` stays `0`. Details are in [`loadtest.md`](loadtest.md).

## AI ops

`ai-ops` on `:8086` reads JSON logs and Prometheus and answers time-boxed questions such as a 20:03 checkout error spike. MCP tools are `explain_incident`, `query_logs`, and `query_metrics`. It does not sit on the reserve path. Details are in [`ai-ops.md`](ai-ops.md).

## Storefront

The Vite client lists catalog products, waits in the gateway waiting room, reserves, checks out with an `Idempotency-Key`, and polls order status. It shows the correlation id on errors. Catalog stock is never the write path. Details are in [`frontend.md`](frontend.md).

## Helm observability

The chart runs Prometheus and Grafana beside the services. Logs from every pod land on one host path so `ai-ops` can read them. `PROMETHEUS_URL` points at the in-cluster Prometheus service.

## Chaos, Helm, and bonus

Catalog and notification consumers can be killed and restarted; they catch up without double apply. Dead notifications replay from `notify.dlq.v1`. Helm deploys the services. Nearest-store reserve and restock suggestions sit beside the original public contracts. See [`chaos.md`](chaos.md), [`helm.md`](helm.md), and [`bonus.md`](bonus.md).

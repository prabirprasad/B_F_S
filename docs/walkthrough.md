# Walkthrough

Notes for the questions in [`CONTEXT.txt`](../CONTEXT.txt) section 15.

## Consistency model

Inventory writes are strongly consistent per `(store_id, product_id)`. The last unit is decided by one PostgreSQL `UPDATE ... WHERE available >= :qty`, plus `CHECK (available >= 0)` and `available + reserved = on_hand`. Redis and the catalog cache never decide a sale.

Catalog reads are eventually consistent. `available` may lag by seconds. A stale "in stock" can produce a later `409`. It cannot oversell.

Checkout is a saga. Order status is strongly stored in checkout Postgres. Hold, payment, confirm, and release finish across services through HTTP, signed webhooks, timeouts, and retries.

Notifications are best-effort. A unique `event_id` keeps a redelivery from sending twice.

## Hardest race

The hard race is the last unit against TTL expiry and a late payment webhook.

1. Shopper A reserves the last unit.
2. Checkout holds it and waits for payment.
3. The payment webhook is late. Checkout times out, releases the hold, and marks the order `FAILED`.
4. The success webhook then arrives.

Checkout must refund and must not confirm. Inventory confirm of a `RELEASED` reservation fails. A success that wins before timeout confirms stock; a concurrent timeout then sees `CONFIRMED` and marks the order confirmed instead of putting units back on sale.

Eval reset is a separate cut: it releases open holds and writes exact stock, so a hammer run cannot inherit leftover reservations.

## Why Redpanda / Kafka

Reserve and checkout need an immediate HTTP answer. Catalog and notifications do not. The log gives:

- per-product order, because the partition key is `storeId:productId`
- replay from the earliest offset after a consumer restart
- at-least-once delivery, which consumers make safe with `eventId` and `aggregateVersion`

The outbox writes the event in the same transaction as the stock or order change. The relay publishes only after commit and marks the row published only after the broker ack.

## What breaks first at 10x

The hot row is one `(store, product)` in PostgreSQL. Every reserve for that SKU serializes on that row.

The gateway admission path is next: waiting room, per-user limits, and inventory bulkheads. If those stay open, the inventory Hikari pool fills and reserve latency climbs.

After that, outbox lag and catalog consumer lag grow. Catalog stays readable with `stock_status=APPROXIMATE`. Writes shed with `429` when outbox lag or pool waiters rise, so checkout does not collapse the way it did at 3,000 RPS.

Notification delay is allowed. Orders still confirm while the worker is down.

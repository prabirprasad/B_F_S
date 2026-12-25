# Event schemas

Every event uses this envelope. The JSON Schema is [`schemas/event-envelope.schema.json`](schemas/event-envelope.schema.json).

```json
{
  "eventId": "uuid",
  "eventType": "inventory.reservation-created",
  "schemaVersion": 1,
  "occurredAt": "2026-12-25T14:30:00Z",
  "correlationId": "uuid",
  "causationId": "uuid",
  "aggregateType": "stock_item",
  "aggregateId": "store-1:sku-hot-1",
  "aggregateVersion": 12,
  "partitionKey": "store-1:sku-hot-1",
  "payload": {}
}
```

Consumers store `eventId`. If `aggregateVersion` is less than or equal to the version already applied, they skip. Redelivery and replay are then safe.

## Topic `inventory.events.v1`

Partition key: `storeId:productId`

### `inventory.stock-adjusted`

```json
{
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "available": 50,
  "reserved": 0,
  "onHand": 50,
  "version": 13,
  "reason": "SEEDED"
}
```

`reason`: `SEEDED` | `RESTOCK` | `CORRECTION`

### `inventory.reservation-created`

```json
{
  "reservationId": "uuid",
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "userId": "uuid",
  "qty": 1,
  "available": 49,
  "reserved": 1,
  "expiresAt": "2026-12-25T14:35:00Z",
  "version": 14
}
```

### `inventory.reservation-held`

```json
{
  "reservationId": "uuid",
  "orderId": "uuid",
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "qty": 1,
  "version": 14
}
```

Hold does not change stock counters. `aggregateVersion` stays at the stock version.

### `inventory.reservation-confirmed`

```json
{
  "reservationId": "uuid",
  "orderId": "uuid",
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "qty": 1,
  "available": 49,
  "reserved": 0,
  "version": 15
}
```

### `inventory.reservation-released`

```json
{
  "reservationId": "uuid",
  "userId": "uuid",
  "orderId": "uuid",
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "qty": 1,
  "available": 50,
  "reserved": 0,
  "reason": "TTL_EXPIRED",
  "version": 15
}
```

`reason`: `TTL_EXPIRED` | `PAYMENT_FAILED` | `PAYMENT_TIMEOUT` | `CHECKOUT_FAILED` | `USER_CANCELLED` | `EVAL_RESET`

`orderId` is omitted when the reservation was never held.

### `inventory.sold-out`

Written when reserve finds no remaining units. Catalog ignores it because the payload has no stock `version`. The notification worker sends a `SOLD_OUT` notice to the shopper.

```json
{
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "userId": "uuid",
  "available": 0,
  "reserved": 10,
  "onHand": 10
}
```

## Topic `checkout.orders.v1`

Partition key: `orderId`

### `order.placed`

```json
{
  "orderId": "uuid",
  "userId": "uuid",
  "reservationId": "uuid",
  "storeId": "store-1",
  "productId": "sku-hot-1",
  "qty": 1,
  "amount": 19900,
  "status": "PENDING_PAYMENT"
}
```

### `order.confirmed`

```json
{
  "orderId": "uuid",
  "userId": "uuid",
  "reservationId": "uuid",
  "paymentId": "uuid",
  "status": "CONFIRMED"
}
```

### `order.failed`

```json
{
  "orderId": "uuid",
  "userId": "uuid",
  "reservationId": "uuid",
  "reason": "PAYMENT_TIMEOUT",
  "status": "FAILED"
}
```

### `order.payment-refunded`

```json
{
  "orderId": "uuid",
  "userId": "uuid",
  "paymentId": "uuid",
  "reason": "LATE_SUCCESS_AFTER_FAILURE"
}
```

## Outbox rule

Write the business row and the outbox row in one PostgreSQL transaction. Publish only after that commit. Mark the outbox row published only after the broker ack. Delivery is at-least-once. Consumers are idempotent.

The inventory relay publishes to `inventory.events.v1` with key `storeId:productId`. The checkout relay publishes to `checkout.orders.v1` with key `orderId`. Replay is `POST /internal/outbox/replay` with header `X-Internal-Token`.

## Topic `notify.dlq.v1`

The notification worker publishes the original event envelope here after `NOTIFY_MAX_ATTEMPTS` failed sends. Replay is `POST /internal/notifications/dlq/replay` with header `X-Internal-Token`.

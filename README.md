# Blinkut Flash Sale

Zero-oversell inventory for a festival spike across 500 dark stores.

This repository is built in sections. Inventory reserve, the outbox relay, and the catalog read model are in place.

The working specification is [`CONTEXT.txt`](CONTEXT.txt).

## What is in the repo now

- Docker Compose: PostgreSQL, Redis, Redpanda
- Maven multi-module build: `contracts`, `platform`, `inventory-service`, `catalog-service`
- PostgreSQL schema `inventory` with `available >= 0` and `available + reserved = on_hand`
- `POST /api/eval/setup` (only when `EVAL_ENABLED=true`)
- `POST /api/cart/reserve` with Bearer auth, `409` sold out
- Reservation TTL sweeper using the database clock and `SKIP LOCKED`
- Internal hold / confirm / release for the later checkout saga
- Transactional outbox plus a relay that publishes `inventory.events.v1`
- Catalog CQRS read model with Redis cache and `GET /api/stores/{storeId}/products`
- OpenAPI for the inventory and catalog HTTP surfaces
- Event envelope and inventory event schemas in [`docs/events.md`](docs/events.md)

Later sections add the checkout saga, gateway spike protection, notification worker, load test, observability, and the JavaScript storefront.

## Requirements

- Java 21
- Docker Compose
- Windows, macOS, or Linux

Maven does not need to be installed globally. Use the wrapper.

## Run locally

```bash
cp .env.example .env
docker compose up -d
```

On Windows PowerShell:

```powershell
Copy-Item .env.example .env
docker compose up -d
```

Set `EVAL_ENABLED=true` in the shell, then start inventory from the repo root:

```bash
EVAL_ENABLED=true ./mvnw -pl inventory-service -am spring-boot:run
```

On Windows:

```powershell
$env:EVAL_ENABLED = "true"
.\mvnw.cmd -pl inventory-service -am spring-boot:run
```

Start catalog in a second terminal:

```bash
./mvnw -pl catalog-service -am spring-boot:run
```

On Windows:

```powershell
.\mvnw.cmd -pl catalog-service -am spring-boot:run
```

Inventory listens on `http://localhost:8080`. Catalog listens on `http://localhost:8082`.

- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Health: `http://localhost:8080/actuator/health`

`EVAL_ENABLED` defaults to `false`. Set `EVAL_ENABLED=true` locally and on the eval deployment so `POST /api/eval/setup` is registered.

## Required contracts in this section

### `GET /api/stores/{storeId}/products`

Served by catalog on port `8082`. Header: `Authorization: Bearer <token>`

Returns the cached read model. `available` may lag inventory by seconds. This path never writes stock.

```json
{
  "store_id": "store-1",
  "products": [
    {
      "product_id": "sku-hot-1",
      "name": "sku-hot-1",
      "price": 19900,
      "available": 49,
      "stock_status": "FRESH"
    }
  ]
}
```

### `POST /api/eval/setup`

Enabled only when `EVAL_ENABLED=true`. Otherwise the route returns `404`.

```json
{
  "store_id": "store-1",
  "product_id": "sku-hot-1",
  "stock": 50,
  "users": 100
}
```

Resets that product to exactly `stock` available, releases open reservations, and returns:

```json
{
  "users": [
    { "id": "…", "token": "…" }
  ]
}
```

### `POST /api/cart/reserve`

Header: `Authorization: Bearer <token>`

```json
{
  "store_id": "store-1",
  "product_id": "sku-hot-1",
  "qty": 1
}
```

- `201` `{ "reservation_id": "…", "expires_at": "…" }`
- `409` sold out
- `401` missing or invalid token
- `404` unknown store/product

`qty` defaults to `1` when omitted. Allowed range is `1..10`.

## Consistency

Inventory writes are strongly consistent per `(store_id, product_id)`. The last unit is decided by a conditional PostgreSQL update, not by Redis or the catalog cache.

```sql
UPDATE inventory.stock_items
   SET available = available - :qty,
       reserved  = reserved  + :qty,
       version   = version   + 1
 WHERE store_id = :store_id
   AND product_id = :product_id
   AND available >= :qty;
```

If that statement updates zero rows, the caller is sold out. The reservation row and the outbox event are inserted in the same transaction. The relay publishes those events to Redpanda after commit. If the broker is down, reserve still succeeds and the unpublished rows retry.

## Tests

```bash
./mvnw test
```

Concurrency tests start PostgreSQL with Testcontainers and need Docker.

## Environment

See [`.env.example`](.env.example). Important flags:

| Variable | Purpose |
| --- | --- |
| `EVAL_ENABLED` | Registers `POST /api/eval/setup` |
| `TOKEN_SECRET` | HMAC secret for shopper tokens |
| `INTERNAL_TOKEN` | Shared secret for `/internal/**` |
| `RESERVATION_TTL_SECONDS` | Active hold lifetime, default `300` |
| `RESERVATION_HOLD_SECONDS` | Checkout hold lease, default `900` |
| `KAFKA_BOOTSTRAP_SERVERS` | Redpanda/Kafka bootstrap, default `localhost:9092` |
| `OUTBOX_RELAY_ENABLED` | Publishes unpublished outbox rows, default `true` |
| `CATALOG_PORT` | Catalog HTTP port, default `8082` |
| `REDIS_HOST` | Redis host for the catalog cache, default `localhost` |

## Manual git

Commit locally when a section is ready. Do not force-push. Remote: `https://github.com/prabirprasad/Blinkut-Flash-Sale.git`

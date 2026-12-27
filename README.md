# Blinkut Flash Sale

Zero-oversell inventory for a festival spike across 500 dark stores.

Inventory reserve, the outbox relay, the catalog read model, the checkout saga, the gateway, the notification worker, observability, the k6 load test, the AI ops copilot, the JavaScript storefront, chaos drills, Helm, and the bonus fulfilment paths are in place.

The working specification is [`CONTEXT.txt`](CONTEXT.txt).

## What is in the repo now

- Docker Compose: PostgreSQL, Redis, Redpanda, Prometheus, Grafana
- Maven multi-module build: `contracts`, `platform`, `inventory-service`, `catalog-service`, `checkout-service`, `payment-mock`, `gateway`, `notification-worker`, `ai-ops`
- PostgreSQL schema `inventory` with `available >= 0` and `available + reserved = on_hand`
- `POST /api/eval/setup` (only when `EVAL_ENABLED=true`)
- `POST /api/cart/reserve` with Bearer auth, `409` sold out
- Reservation TTL sweeper using the database clock, locking stock before the reservation
- Internal hold / confirm / release used by checkout
- Transactional outbox plus a relay that publishes `inventory.events.v1`
- Catalog CQRS read model with Redis cache and `GET /api/stores/{storeId}/products`
- Checkout saga: `POST /api/checkout`, `GET /api/orders/{id}`, signed `POST /api/payments/webhook`
- Payment mock with delayed, signed, sometimes failing, dropped, or duplicated webhooks
- Gateway on `:8084` with public read-only catalogue access, Bearer-authenticated writes/orders, Redis rate limits, waiting room, bulkheads, and `429` + `Retry-After`
- Notification worker on `:8085` consuming order and inventory events, with retries and `notify.dlq.v1`
- OpenAPI for the inventory, catalog, checkout, payment, gateway, and notification HTTP surfaces
- Prometheus metrics, JSON access logs, and a Grafana dashboard
- Event envelope and inventory/order event schemas in [`docs/events.md`](docs/events.md)
- k6 load test with an oversell assertion in [`docs/loadtest.md`](docs/loadtest.md)
- AI ops copilot and MCP server in [`docs/ai-ops.md`](docs/ai-ops.md)
- JavaScript storefront in [`docs/frontend.md`](docs/frontend.md)
- Render free-tier storefront Blueprint in [`render.yaml`](render.yaml), with deployment scope and limitations in [`docs/render-deployment.md`](docs/render-deployment.md)
- Chaos drills and DLQ replay in [`docs/chaos.md`](docs/chaos.md)
- Helm chart in [`docs/helm.md`](docs/helm.md)
- Single-VM Compose deployment with Caddy HTTPS in [`docs/deployment.md`](docs/deployment.md)
- Nearest-store fulfilment and restock suggestions in [`docs/bonus.md`](docs/bonus.md)
- Reviewer walkthrough notes in [`docs/walkthrough.md`](docs/walkthrough.md)

Observability is in [`docs/observability.md`](docs/observability.md). Grafana is `http://localhost:3000`. The storefront is `http://localhost:5173`.

## Requirements

- Java 21
- Docker Compose
- k6, for the load test
- Node.js 20+, for the storefront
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

Start payment mock, checkout, catalog, gateway, and the notification worker in separate terminals:

```bash
./mvnw -pl payment-mock -am spring-boot:run
./mvnw -pl checkout-service -am spring-boot:run
./mvnw -pl catalog-service -am spring-boot:run
EVAL_ENABLED=true ./mvnw -pl gateway -am spring-boot:run
./mvnw -pl notification-worker -am spring-boot:run
./mvnw -pl ai-ops -am spring-boot:run
```

On Windows:

```powershell
.\mvnw.cmd -pl payment-mock -am spring-boot:run
.\mvnw.cmd -pl checkout-service -am spring-boot:run
.\mvnw.cmd -pl catalog-service -am spring-boot:run
$env:EVAL_ENABLED = "true"
.\mvnw.cmd -pl gateway -am spring-boot:run
.\mvnw.cmd -pl notification-worker -am spring-boot:run
.\mvnw.cmd -pl ai-ops -am spring-boot:run
```

Start the storefront:

```bash
cd frontend
npm install
npm run dev
```

Public traffic goes to the gateway at `http://localhost:8084`. Inventory listens on `http://localhost:8080`. Checkout listens on `http://localhost:8081`. Catalog listens on `http://localhost:8082`. Payment mock listens on `http://localhost:8083`. The notification worker listens on `http://localhost:8085`. The AI ops copilot listens on `http://localhost:8086`.

- Swagger UI: `http://localhost:8084/swagger-ui.html`
- Health: `http://localhost:8084/actuator/health`
- Prometheus: `http://localhost:9090`
- Grafana: `http://localhost:3000`
- Storefront: `http://localhost:5173`

`EVAL_ENABLED` defaults to `false`. Enable it only in a private evaluation environment: `POST /api/eval/setup` resets inventory and issues shopper tokens. Never enable this destructive endpoint on the public storefront deployment.

## Required contracts in this section

### `GET /api/stores/{storeId}/products`

Served by the gateway on port `8084`. **Public read-only endpoint; no shopper token is required.**

The gateway and catalog service apply IP-based rate limiting. Returns the cached read model. `available` may lag inventory by seconds. This path never writes stock. All reservation, checkout, and order routes still require a valid shopper Bearer token.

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

Served by the gateway on port `8084`. Enabled only when `EVAL_ENABLED=true`. Otherwise the route returns `404`.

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

Served by the gateway on port `8084`. Header: `Authorization: Bearer <token>`

```json
{
  "store_id": "store-1",
  "product_id": "sku-hot-1",
  "qty": 1
}
```

- `201` `{ "reservation_id": "…", "expires_at": "…" }`
- `409` sold out
- `429` with `Retry-After` when the waiting room or rate limit sheds the caller
- `401` missing or invalid token
- `404` unknown store/product

`qty` defaults to `1` when omitted. Allowed range is `1..10`.

### `POST /api/checkout`

Served by the gateway on port `8084`. Headers: `Authorization: Bearer <token>`, `Idempotency-Key`.

```json
{ "reservation_id": "…" }
```

Returns `{ "id": "…", "status": "PENDING_PAYMENT", "reservation_id": "…" }`. The same key returns the same order. A second key for the same reservation returns `409`.

### `GET /api/orders/{id}`

Served by the gateway on port `8084`. Returns the order. Status is `CONFIRMED` once the signed payment webhook succeeds.

### `POST /api/payments/webhook`

Served by the gateway on port `8084`. Header `X-Signature: t=<unix seconds>,v1=<hex>`. `v1` is HMAC-SHA256 of `t + "." + raw body` with secret `whsec_aiopen_r2_test`. Bad signatures return `401`. Duplicate webhooks are ignored.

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

Load test, after the stack is up:

```bash
k6 run loadtest/k6/flash-sale.js
```

## Environment

See [`.env.example`](.env.example). Important flags:

| Variable | Purpose |
| --- | --- |
| `EVAL_ENABLED` | Registers `POST /api/eval/setup`; keep false on public deployments |
| `TOKEN_SECRET` | HMAC secret for shopper tokens |
| `INTERNAL_TOKEN` | Shared secret for `/internal/**` |
| `RESERVATION_TTL_SECONDS` | Active hold lifetime, default `300` |
| `RESERVATION_HOLD_SECONDS` | Checkout hold lease, default `900` |
| `KAFKA_BOOTSTRAP_SERVERS` | Redpanda/Kafka bootstrap, default `localhost:9092` |
| `OUTBOX_RELAY_ENABLED` | Publishes unpublished outbox rows, default `true` |
| `GATEWAY_PORT` | Public gateway HTTP port, default `8084` |
| `CATALOG_PORT` | Catalog HTTP port, default `8082` |
| `CHECKOUT_PORT` | Checkout HTTP port, default `8081` |
| `WAITING_ROOM_ADMIT_PER_SECOND` | Flash-product admissions per second, default `500` |
| `USER_RATE_LIMIT_PER_SECOND` | Per-user write limit, default `30` |
| `NOTIFY_PORT` | Notification worker HTTP port, default `8085` |
| `NOTIFY_MAX_ATTEMPTS` | Failed sends before DLQ, default `5` |
| `PAYMENT_PORT` | Payment mock HTTP port, default `8083` |
| `PAYMENT_WEBHOOK_SECRET` | HMAC secret for payment webhooks |
| `PAYMENT_TIMEOUT_SECONDS` | Pending payment timeout, default `120` |
| `REDIS_HOST` | Redis host for the catalog cache, default `localhost` |
| `PROMETHEUS_PORT` | Prometheus UI, default `9090` |
| `GRAFANA_PORT` | Grafana UI, default `3000` |
| `AI_OPS_PORT` | AI ops copilot, default `8086` |
| `LOG_DIR` | JSON log directory for the copilot, default `logs` |

## Manual git

Commit locally when a section is ready. Do not force-push. Remote: `https://github.com/prabirprasad/Blinkut-Flash-Sale.git`

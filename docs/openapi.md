# Public OpenAPI

The gateway is the public contract. Swagger UI is `http://localhost:8084/swagger-ui.html`. The machine-readable document is `http://localhost:8084/v3/api-docs`. Request and response bodies on that document use the same records as the owning services.

Each backend also publishes its own OpenAPI on its port under `/v3/api-docs`.

| Method | Path | Auth | Owner |
| --- | --- | --- | --- |
| `GET` | `/api/stores/{storeId}/products` | Bearer | catalog |
| `POST` | `/api/cart/reserve` | Bearer | inventory. Waiting-room `429` includes `position`. |
| `POST` | `/api/checkout` | Bearer + `Idempotency-Key` | checkout |
| `GET` | `/api/orders/{id}` | Bearer | checkout |
| `POST` | `/api/payments/webhook` | `X-Signature` | checkout |
| `POST` | `/api/eval/setup` | none, only if `EVAL_ENABLED=true` | inventory |
| `GET` | `/api/products/{productId}/nearest` | Bearer | inventory |
| `POST` | `/api/cart/reserve-nearest` | Bearer | inventory |

The AI ops copilot is not a public shopper route. It listens on `:8086`:

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/ops/ask` | Answer a time-boxed question from logs and metrics |
| `GET` | `/api/ops/logs` | Query JSON logs |
| `GET` | `/api/ops/metrics` | Run a Prometheus query |
| `POST` | `/mcp` | MCP JSON-RPC tools |

Internal routes use `X-Internal-Token`:

- inventory hold, confirm, release, outbox replay, restock suggestions
- payment create and refund
- checkout outbox replay
- notification list and DLQ replay

Event payloads are documented in [`events.md`](events.md). The envelope schema is [`schemas/event-envelope.schema.json`](schemas/event-envelope.schema.json).

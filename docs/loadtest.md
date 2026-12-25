# Load test

The k6 script is [`loadtest/k6/flash-sale.js`](../loadtest/k6/flash-sale.js). It uses the public gateway on `:8084` and the exact eval hook.

## What it does

1. `POST /api/eval/setup` with a small stock and many users, then wait until catalog `available` matches the seeded stock.
2. Concurrent `POST /api/cart/reserve`.
3. Winners `POST /api/checkout` with a unique `Idempotency-Key`.
4. Poll `GET /api/orders/{id}` until the payment webhook settles the order.
5. Count confirmed units against the seeded stock.
6. Read inventory `blinkut_oversell` and fail if it is not `0`.

Catalog reads run in parallel so the report includes browse traffic during the spike.

`409` sold out and `429` shed are expected. The script retries `429` using `Retry-After`. Other `4xx` and `5xx` count as errors.

## Run

Start Compose and every service with `EVAL_ENABLED=true` on inventory and the gateway. Then:

```bash
k6 run loadtest/k6/flash-sale.js
```

Smaller reviewer run, which is also the default:

```bash
k6 run -e STOCK=10 -e USERS=40 loadtest/k6/flash-sale.js
```

Larger local run:

```bash
k6 run -e STOCK=50 -e USERS=200 -e CATALOG_DURATION=45s loadtest/k6/flash-sale.js
```

The summary prints requests per second, p95, error rate, confirmed units, and `oversell_count`. The run fails if confirmed units exceed seeded stock or the inventory oversell gauge is not `0`.

Payment mock defaults can fail some payments. A dropped success webhook keeps retrying until checkout accepts it, including after a timeout so a late success can refund. Confirmed units may still be lower than stock when payments fail. That is not oversell.

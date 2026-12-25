# Storefront

The JavaScript client lives in [`frontend/`](../frontend). It talks only to the gateway.

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. Vite proxies `/api` to `http://localhost:8084`.

The page can:

- seed a local store with `POST /api/eval/setup` when `EVAL_ENABLED=true`
- wait until catalog `available` matches the seeded stock
- list catalog products for a store
- reserve, then checkout with an `Idempotency-Key` that is reused if checkout is retried
- reserve from the nearest store that still has stock
- show waiting-room position and retry after `429`
- poll `GET /api/orders/{id}` until `CONFIRMED` or `FAILED`
- show the correlation id on errors

Catalog `available` is a cached read. A successful reserve is decided by inventory.

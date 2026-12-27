# Storefront

The JavaScript client lives in [`frontend/`](../frontend) and calls only the API gateway.

## Run locally

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. Vite proxies `/api` to `http://localhost:8084` during local development.

## Deploying the frontend

Set the Vercel project root to `frontend`, build command to `npm run build`, and output directory to `dist`.

Set the Vercel environment variable:

- `VITE_API_BASE_URL`: the public HTTPS base URL of the deployed gateway, with no trailing slash (for example, `https://your-gateway.example.com`).

The frontend defaults to a same-origin API when this variable is empty.

## Customer experience

- Browse the store catalogue and prices without signing in.
- Catalogue reads are public and read-only; gateway and catalog service rate-limit the public route.
- Enter a shopper access token only when reserving or checking out.
- Reserve stock through the inventory-backed gateway endpoint.
- Checkout with an `Idempotency-Key` that is reused if checkout is retried.
- Show waiting-room position and retry after `429`.
- Poll `GET /api/orders/{id}` until `CONFIRMED` or `FAILED`.

The current backend has token validation and an evaluation-only token issuer, but no customer registration or login provider yet. The storefront therefore accepts a previously issued shopper token for the protected actions. Do not enable `POST /api/eval/setup` on a public deployment: it resets stock and is intended only for private evaluation. When enabled privately, it is exposed by the `EVAL_ENABLED=true` environment flag. The hook is destructive: it resets the selected product's stock and issues evaluation tokens. Do not enable it on a public deployment.

Catalog `available` is a cached read model and can lag inventory. A successful reserve is decided by the inventory service, not by the catalogue display.

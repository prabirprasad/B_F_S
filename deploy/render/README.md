# Deploy Blinkut on Render (free demo profile)

## What the Blueprint creates
- Static storefront preview
- Seven separate Spring Boot web services: gateway, inventory, catalog, checkout, payment mock, notification worker, and AI Ops
- One shared Render Postgres database
- One Render Key Value cache
- PostgreSQL-backed event delivery for this Render profile; the existing Kafka profile remains available for local/VM deployments

## Deploy from Android
1. Open https://dashboard.render.com/blueprints and sign in.
2. Choose **New Blueprint Instance** (or **New + Blueprint**, depending on the dashboard layout).
3. Connect the GitHub repository `prabirprasad/B_F_S`.
4. Select branch `feat/render-postgres-event-transport` and the root `render.yaml`.
5. Review the resources and select **Apply** / **Deploy Blueprint**.
6. Wait for the database, cache, and services to finish their first deploy. The first Docker builds can take several minutes.
7. Open the `blinkut-gateway` service and check **Logs** and **Events**. Its health endpoint is `/actuator/health`.

## Important
- This is a temporary demo environment, not production hosting. Render free web services sleep after 15 minutes without inbound traffic and need about a minute to wake up.
- Render free Postgres expires 30 days after creation and has a 1 GB storage limit. Export important data before expiry.
- Render free Key Value is memory-only and can lose its cache on restart.
- Free web services share 750 instance-hours per workspace per month. Seven services can consume that allowance quickly if they remain active.
- The storefront intentionally stays in demo mode. It can display the public catalogue, but reservation/checkout in the UI needs a real shopper login/token flow. The API's evaluator setup endpoint remains disabled in the public blueprint.
- Backend services use the public `onrender.com` service URLs for synchronous service-to-service calls. A sleeping dependency can cause a slow first request.
- The shared PostgreSQL event queue is durable and idempotent, but it is not a substitute for Kafka's partition throughput or a production message broker under the stated 3,000+ RPS flash-sale load.

## Smoke checks after deploy
- Gateway: `https://blinkut-gateway.onrender.com/actuator/health`
- Inventory: `https://blinkut-inventory-api.onrender.com/actuator/health`
- Catalog: `https://blinkut-catalog-api.onrender.com/actuator/health`
- Checkout: `https://blinkut-checkout-api.onrender.com/actuator/health`

A healthy response proves that the process is up; it does not by itself prove end-to-end checkout. Run the repository's integration tests for concurrency, idempotency, webhook handling, and event delivery before treating this as ready for a flash-sale load test.

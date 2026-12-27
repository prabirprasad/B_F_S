# Render deployment (free-tier demo)

## What this Blueprint deploys

This Blueprint deploys the static storefront plus the Spring Boot gateway, inventory, catalog, checkout, payment mock, notification worker, AI Ops service, PostgreSQL, and Key Value. The Render free-tier topology is intended for functional demonstrations, not production flash-sale traffic.

The storefront is configured to use the live gateway (`VITE_DEMO_MODE=false`, `VITE_API_BASE_URL` set to the public gateway URL). Catalogue data is served by the backend. Reservation and checkout routes require a valid shopper Bearer token. There is not yet a customer registration / identity provider; a shopper token must be issued by a trusted operator or identity integration.

This is intentional: the current backend is a multi-service Spring Boot system with PostgreSQL, Redis, and Kafka-compatible Redpanda dependencies. Render's free web services have 512 MB RAM and share 750 free instance hours per workspace per month; free Postgres expires after 30 days and free Key Value is in-memory and may lose data on restart. A full always-on deployment is therefore not a reliable free-tier target. See https://render.com/docs/free.

## Deploy from the Render dashboard

1. Open https://dashboard.render.com.
2. Tap **New** and choose **Blueprint**.
3. Select the GitHub repository `prabirprasad/B_F_S`.
4. Select branch `feat/premium-storefront`.
5. Keep the Blueprint path as `render.yaml` (repository root).
6. Review the resource list. It should contain exactly one **Static Site** named `blinkut-storefront-preview`.
7. Confirm the resource is a static site and has no paid compute plan, database, or Key Value resource.
8. Tap **Apply** / **Deploy Blueprint**.
9. Wait for the build to finish, then open the generated `onrender.com` URL.

## Build settings in this repository

- Root directory: `frontend`
- Build command: `npm ci && npm run build`
- Publish directory: `dist`
- Build environment: `VITE_DEMO_MODE=true`

## Updating the preview

Render watches the selected branch and automatically rebuilds the static site after commits to that branch.

## Connecting a real backend later

The deployed storefront already targets the gateway and uses live catalogue mode. Keep `EVAL_ENABLED=false` on the public deployment. Do not expose `POST /api/eval/setup` publicly; keep `EVAL_ENABLED=false`.

The existing full backend architecture and Docker Compose deployment remain in the repository for local development or a suitable VM/container host. The Render static preview is a UI demonstration, not a load-test or zero-oversell evaluation deployment.

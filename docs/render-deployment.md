# Render deployment

## Scope

This Blueprint deploys the Blinkut JavaScript storefront as a Render Static Site. It does **not** deploy the Spring Boot backend, PostgreSQL, Redis, or Kafka/Redpanda.

The existing backend is a multi-service system. A storefront deployment alone does not make reservation, checkout, or order-status APIs available. Configure `VITE_API_BASE_URL` only after a compatible public API gateway has been deployed.

## Deploy

1. In Render, choose **New → Blueprint**.
2. Connect `prabirprasad/B_F_S`.
3. Select branch `feat/premium-storefront`.
4. Confirm the Blueprint file is `render.yaml`.
5. Review the resource list. It should contain only the `blinkut-storefront` static site.
6. Deploy the Blueprint. Static sites are free on Render.
7. After the first successful build, open the generated `onrender.com` URL.

## API configuration

The Blueprint intentionally leaves `VITE_API_BASE_URL` as a dashboard-managed environment variable. Do not set it to the storefront URL. Set it to the public HTTPS base URL of the Blinkut API gateway only after that backend is deployed and its required dependencies are reachable.

If it is left blank, the frontend sends API requests to the same origin. Since this Blueprint does not deploy an API, catalogue and checkout actions will not work until the API is configured.

## Free-tier cautions

Render static sites are free, but this does not make the multi-service backend free to run. Free Render Postgres expires after 30 days, free web services spin down after 15 minutes idle, and free instance hours are shared across the workspace. Do not add paid services or databases without checking their plan and cost.

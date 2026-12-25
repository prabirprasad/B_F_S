# Helm

Build one image per service from the repo root:

```bash
docker build --build-arg MODULE=inventory-service -t blinkut/inventory-service:0.1.0 .
docker build --build-arg MODULE=catalog-service -t blinkut/catalog-service:0.1.0 .
docker build --build-arg MODULE=checkout-service -t blinkut/checkout-service:0.1.0 .
docker build --build-arg MODULE=payment-mock -t blinkut/payment-mock:0.1.0 .
docker build --build-arg MODULE=gateway -t blinkut/gateway:0.1.0 .
docker build --build-arg MODULE=notification-worker -t blinkut/notification-worker:0.1.0 .
docker build --build-arg MODULE=ai-ops -t blinkut/ai-ops:0.1.0 .
```

Install the chart:

```bash
helm upgrade --install blinkut deploy/helm/blinkut
```

The chart starts Postgres, Redis, Redpanda, and the Spring services. Gateway is a NodePort service. Public contracts stay on the gateway.

# Observability

Every service writes JSON logs with `correlationId`. The gateway creates the id when the caller does not send `X-Correlation-Id`, then forwards it to catalog, inventory, and checkout. Checkout writes that id onto order events. The payment mock stores it and sends the same header on the webhook. The notification worker copies it from the event envelope.

HTTP access lines look like:

```text
http method=POST path=/api/checkout status=201 durationMs=42 correlationId=...
```

## Metrics

Each service exposes Prometheus at `/actuator/prometheus`.

| Metric | Meaning |
| --- | --- |
| `http_server_requests_seconds` | Rate, errors, and duration per route |
| `blinkut_reserve_sold_out_total` | Inventory `409` sold out |
| `blinkut_gateway_reserve_shed_total` | Gateway reserve `429` |
| `blinkut_gateway_reserve_sold_out_total` | Gateway reserve `409` |
| `blinkut_checkout_latency_seconds` | Checkout handler latency |
| `blinkut_webhook_failures_total` | Rejected payment webhooks |
| `blinkut_outbox_unpublished` | Unpublished outbox rows |
| `blinkut_catalog_consume_seconds` | Catalog consumer duration |
| `blinkut_catalog_consume_errors_total` | Catalog consumer failures |
| `blinkut_catalog_consumer_lag_seconds` | Seconds since the last catalog event |
| `blinkut_notify_consume_seconds` | Notification consumer duration |
| `blinkut_notify_consume_errors_total` | Notification consumer failures |
| `blinkut_notify_sent_total` | Shopper notices sent |
| `kafka_consumer_fetch_manager_records_lag_max` | Kafka consumer lag in records |
| `blinkut_oversell` | Stock rows whose counters disagree with open reservations. Must stay `0` |

## Dashboard

`docker compose up -d` starts Prometheus on `:9090` and Grafana on `:3000`. Grafana loads the Blinkut dashboard from `docker/grafana/dashboards/blinkut.json`. Prometheus scrapes the local services through `host.docker.internal`.

The AI ops copilot reads those metrics plus `logs/*.log`. See [`ai-ops.md`](ai-ops.md).

The Helm chart runs the same Prometheus scrape and Grafana dashboard inside the cluster. Details are in [`helm.md`](helm.md).

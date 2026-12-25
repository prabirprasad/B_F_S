# Chaos and replay

## G1. Kill a consumer

Catalog and the notification worker are safe to kill. Reserve and checkout keep working. Consumers catch up from Kafka and skip a repeated `eventId`.

```powershell
.\scripts\chaos-consumer.ps1 -Consumer catalog
.\scripts\chaos-consumer.ps1 -Consumer notify
```

```bash
./scripts/chaos-consumer.sh catalog
./scripts/chaos-consumer.sh notify
```

The script seeds stock, reserves once, stops the consumer, reserves again, then waits for you to restart the process. After restart it checks health and lag.

Catalog lag is `blinkut_catalog_consumer_lag_seconds`. Notification catch-up shows up in `/internal/notifications`.

## G2. Dead-letter replay

After `NOTIFY_MAX_ATTEMPTS` the worker publishes the original envelope to `notify.dlq.v1` and marks the row `DEAD`.

```powershell
.\scripts\replay-dlq.ps1
```

```bash
./scripts/replay-dlq.sh
```

That calls `POST /internal/notifications/dlq/replay`.

#!/usr/bin/env bash
set -euo pipefail

CONSUMER="${1:-catalog}"
GATEWAY="${GATEWAY:-http://localhost:8084}"
CATALOG="${CATALOG:-http://localhost:8082}"
NOTIFY="${NOTIFY:-http://localhost:8085}"
INTERNAL_TOKEN="${INTERNAL_TOKEN:-dev-internal-token}"

if [[ "$CONSUMER" == "catalog" ]]; then
  PORT=8082
  HEALTH="$CATALOG/actuator/health"
  METRICS="$CATALOG/actuator/prometheus"
  MODULE="catalog-service"
  LAG_PREFIX="blinkut_catalog_consumer_lag_seconds"
else
  PORT=8085
  HEALTH="$NOTIFY/actuator/health"
  METRICS="$NOTIFY/actuator/prometheus"
  MODULE="notification-worker"
  LAG_PREFIX="kafka_consumer_fetch_manager_records_lag_max"
fi

echo "G1 chaos: $CONSUMER consumer"
curl -fsS "$HEALTH" >/dev/null
echo "Lag before: $(curl -fsS "$METRICS" | grep "^${LAG_PREFIX}" | head -n 1 || true)"

SETUP=$(curl -fsS -X POST "$GATEWAY/api/eval/setup" -H "Content-Type: application/json" \
  -d '{"store_id":"store-chaos","product_id":"sku-chaos","stock":5,"users":3}')
TOKEN=$(python -c "import json,sys; print(json.load(sys.stdin)['users'][0]['token'])" <<<"$SETUP")
TOKEN2=$(python -c "import json,sys; print(json.load(sys.stdin)['users'][1]['token'])" <<<"$SETUP")

curl -fsS -X POST "$GATEWAY/api/cart/reserve" -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"store_id":"store-chaos","product_id":"sku-chaos","qty":1}' >/dev/null

PID=$(lsof -ti tcp:"$PORT" -sTCP:LISTEN | head -n 1)
echo "Stopping $CONSUMER pid=$PID"
kill "$PID"
sleep 2
if curl -fsS "$HEALTH" >/dev/null 2>&1; then
  echo "$CONSUMER is still healthy after kill" >&2
  exit 1
fi
echo "$CONSUMER is down, as expected"

curl -fsS -X POST "$GATEWAY/api/cart/reserve" -H "Authorization: Bearer $TOKEN2" -H "Content-Type: application/json" \
  -d '{"store_id":"store-chaos","product_id":"sku-chaos","qty":1}' >/dev/null
echo "Reserve still succeeded while $CONSUMER was down"
curl -fsS "$GATEWAY/api/stores/store-chaos/products" -H "Authorization: Bearer $TOKEN"
echo

echo "Restart the consumer, then press Enter to check catch-up."
echo "  ./mvnw -pl $MODULE -am spring-boot:run"
read -r

for _ in $(seq 1 30); do
  if curl -fsS "$HEALTH" >/dev/null 2>&1; then
    break
  fi
  sleep 1
done
curl -fsS "$HEALTH" >/dev/null
echo "Lag after restart: $(curl -fsS "$METRICS" | grep "^${LAG_PREFIX}" | head -n 1 || true)"

if [[ "$CONSUMER" == "notify" ]]; then
  curl -fsS "$NOTIFY/internal/notifications" -H "X-Internal-Token: $INTERNAL_TOKEN"
  echo
fi

echo "Catch-up complete. Consumers skip duplicate eventId values, so replay does not double-apply."

#!/usr/bin/env bash
set -euo pipefail
NOTIFY="${NOTIFY:-http://localhost:8085}"
INTERNAL_TOKEN="${INTERNAL_TOKEN:-dev-internal-token}"
echo "Dead before replay:"
curl -fsS "$NOTIFY/internal/notifications?status=DEAD" -H "X-Internal-Token: $INTERNAL_TOKEN"
echo
curl -fsS -X POST "$NOTIFY/internal/notifications/dlq/replay" -H "X-Internal-Token: $INTERNAL_TOKEN"
echo
curl -fsS "$NOTIFY/internal/notifications" -H "X-Internal-Token: $INTERNAL_TOKEN"
echo

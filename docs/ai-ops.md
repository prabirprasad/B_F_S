# AI ops

The copilot is `ai-ops` on `:8086`. It reads JSON log files and Prometheus. It does not sit on the reserve or checkout path.

## Logs

Each service writes JSON to `logs/{service}.log` as well as stdout. Start services from the repo root so those files land in one directory. Override with `LOG_DIR`. The Helm chart mounts a shared host path at `/tmp/logs` and points `PROMETHEUS_URL` at the in-cluster Prometheus service.

## Ask a question

```bash
curl -s http://localhost:8086/api/ops/ask \
  -H "Content-Type: application/json" \
  -d "{\"question\":\"why did checkout errors spike at 20:03?\"}"
```

`20:03` is interpreted in `AI_OPS_ZONE`, or the machine zone when that is empty. The window is that minute. You can also pass `from` and `to` as ISO-8601 instants.

The answer uses:

- HTTP status and path from access logs
- checkout and webhook error lines
- gateway `429` shed and `409` sold out
- Prometheus rates for 5xx, webhook failures, shed, checkout p95, outbox lag, catalog lag, and oversell

## MCP

`POST http://localhost:8086/mcp` speaks JSON-RPC 2.0.

Tools:

- `explain_incident`
- `query_logs`
- `query_metrics`

Example:

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "tools/call",
  "params": {
    "name": "explain_incident",
    "arguments": {
      "question": "why did checkout errors spike at 20:03?"
    }
  }
}
```

Swagger UI is `http://localhost:8086/swagger-ui.html`.

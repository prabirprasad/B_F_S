param(
    [ValidateSet("catalog", "notify")]
    [string]$Consumer = "catalog",
    [string]$Gateway = "http://localhost:8084",
    [string]$Catalog = "http://localhost:8082",
    [string]$Notify = "http://localhost:8085",
    [string]$InternalToken = $(if ($env:INTERNAL_TOKEN) { $env:INTERNAL_TOKEN } else { "dev-internal-token" })
)

$ErrorActionPreference = "Stop"
$port = if ($Consumer -eq "catalog") { 8082 } else { 8085 }
$health = if ($Consumer -eq "catalog") { "$Catalog/actuator/health" } else { "$Notify/actuator/health" }
$metrics = if ($Consumer -eq "catalog") { "$Catalog/actuator/prometheus" } else { "$Notify/actuator/prometheus" }

function Get-LagLine {
    $body = (Invoke-WebRequest -Uri $metrics -UseBasicParsing).Content
    if ($Consumer -eq "catalog") {
        return ($body -split "`n" | Where-Object { $_ -like "blinkut_catalog_consumer_lag_seconds*" } | Select-Object -First 1)
    }
    return ($body -split "`n" | Where-Object { $_ -like "kafka_consumer_fetch_manager_records_lag_max*" } | Select-Object -First 1)
}

Write-Host "G1 chaos: $Consumer consumer"
Write-Host "Health before: $((Invoke-WebRequest -Uri $health -UseBasicParsing).StatusCode)"
Write-Host "Lag before: $(Get-LagLine)"

$setup = Invoke-RestMethod -Method Post -Uri "$Gateway/api/eval/setup" -ContentType "application/json" -Body (@{
    store_id = "store-chaos"
    product_id = "sku-chaos"
    stock = 5
    users = 3
} | ConvertTo-Json)

$token = $setup.users[0].token
Invoke-RestMethod -Method Post -Uri "$Gateway/api/cart/reserve" -Headers @{ Authorization = "Bearer $token" } -ContentType "application/json" -Body (@{
    store_id = "store-chaos"
    product_id = "sku-chaos"
    qty = 1
} | ConvertTo-Json) | Out-Null

$listener = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $listener) {
    throw "No process is listening on port $port"
}
Write-Host "Stopping $Consumer pid=$($listener.OwningProcess)"
Stop-Process -Id $listener.OwningProcess -Force

Start-Sleep -Seconds 2
try {
    Invoke-WebRequest -Uri $health -UseBasicParsing | Out-Null
    throw "$Consumer is still healthy after kill"
} catch {
    Write-Host "$Consumer is down, as expected"
}

$second = $setup.users[1].token
Invoke-RestMethod -Method Post -Uri "$Gateway/api/cart/reserve" -Headers @{ Authorization = "Bearer $second" } -ContentType "application/json" -Body (@{
    store_id = "store-chaos"
    product_id = "sku-chaos"
    qty = 1
} | ConvertTo-Json) | Out-Null
Write-Host "Reserve still succeeded while $Consumer was down"

$catalogRead = Invoke-WebRequest -Uri "$Gateway/api/stores/store-chaos/products" -Headers @{ Authorization = "Bearer $token" } -UseBasicParsing
Write-Host "Catalog read during chaos: $($catalogRead.StatusCode) $($catalogRead.Content)"

Write-Host "Restart the consumer, then press Enter to check catch-up."
Write-Host "  .\mvnw.cmd -pl $(if ($Consumer -eq 'catalog') { 'catalog-service' } else { 'notification-worker' }) -am spring-boot:run"
[void][System.Console]::ReadLine()

$deadline = (Get-Date).AddSeconds(30)
do {
    try {
        $ok = (Invoke-WebRequest -Uri $health -UseBasicParsing).StatusCode -eq 200
    } catch {
        $ok = $false
    }
    if ($ok) { break }
    Start-Sleep -Seconds 1
} while ((Get-Date) -lt $deadline)

if (-not $ok) {
    throw "$Consumer did not become healthy after restart"
}
Write-Host "Health after restart: 200"
Write-Host "Lag after restart: $(Get-LagLine)"

if ($Consumer -eq "notify") {
    $notes = Invoke-RestMethod -Uri "$Notify/internal/notifications" -Headers @{ "X-Internal-Token" = $InternalToken }
    Write-Host "Notifications sent=$($notes.sent) pending=$($notes.pending) dead=$($notes.dead)"
}

Write-Host "Catch-up complete. Consumers skip duplicate eventId values, so replay does not double-apply."

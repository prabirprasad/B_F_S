param(
    [string]$Notify = "http://localhost:8085",
    [string]$InternalToken = $(if ($env:INTERNAL_TOKEN) { $env:INTERNAL_TOKEN } else { "dev-internal-token" })
)

$ErrorActionPreference = "Stop"
$headers = @{ "X-Internal-Token" = $InternalToken }
$before = Invoke-RestMethod -Uri "$Notify/internal/notifications?status=DEAD" -Headers $headers
Write-Host "Dead before replay: $($before.dead)"
$result = Invoke-RestMethod -Method Post -Uri "$Notify/internal/notifications/dlq/replay" -Headers $headers
Write-Host "Replayed: $($result.replayed)"
$after = Invoke-RestMethod -Uri "$Notify/internal/notifications" -Headers $headers
Write-Host "After: sent=$($after.sent) pending=$($after.pending) failed=$($after.failed) dead=$($after.dead)"

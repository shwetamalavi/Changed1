# Starts Spring Boot + Cloudflare Quick Tunnel and registers the live origin with
# the permanent Cloudflare Worker at https://transitx.shwetamalavi26.workers.dev
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$envFile = Join-Path $PSScriptRoot ".transitx_worker.env"
$workerOriginApi = "https://transitx.shwetamalavi26.workers.dev/_cf/set-origin"

if (-not (Test-Path $envFile)) {
    throw "Missing .transitx_worker.env containing ORIGIN_ADMIN_KEY."
}

$originAdminKey = ""
Get-Content $envFile | ForEach-Object {
    if ($_ -match "^ORIGIN_ADMIN_KEY=(.+)$") {
        $originAdminKey = $matches[1].Trim()
    }
}
if (-not $originAdminKey) {
    throw "ORIGIN_ADMIN_KEY missing in .transitx_worker.env"
}

# 1. Start Spring Boot if port 5000 is not already listening
$listening = Get-NetTCPConnection -LocalPort 5000 -State Listen -ErrorAction SilentlyContinue
if (-not $listening) {
    Write-Host "Starting Spring Boot on port 5000..."
    Start-Process -FilePath "cmd.exe" -ArgumentList "/c .\mvnw.cmd spring-boot:run" -WorkingDirectory $PSScriptRoot
} else {
    Write-Host "Spring Boot is already listening on port 5000."
}

# 2. Launch cloudflared tunnel and read generated trycloudflare.com URL
$logFile = Join-Path $env:TEMP "transitx_cloudflared.log"
if (Test-Path $logFile) { Remove-Item $logFile -Force }

Write-Host "Starting cloudflared tunnel..."
$proc = Start-Process -FilePath (Join-Path $PSScriptRoot "cloudflared.exe") `
    -ArgumentList "tunnel --protocol http2 --url http://localhost:5000" `
    -RedirectStandardError $logFile -PassThru

$tunnelUrl = $null
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 1
    if (Test-Path $logFile) {
        $txt = Get-Content $logFile -Raw -ErrorAction SilentlyContinue
        if ($txt -match "(https://[a-z0-9-]+\.trycloudflare\.com)") {
            $tunnelUrl = $matches[1]
            break
        }
    }
}

if (-not $tunnelUrl) {
    throw "Failed to obtain trycloudflare.com URL from cloudflared."
}

Write-Host "Live tunnel URL: $tunnelUrl"
$body = @{ origin_url = $tunnelUrl } | ConvertTo-Json
$resp = Invoke-RestMethod -Method Post -Uri $workerOriginApi `
    -Headers @{ Authorization = "Bearer $originAdminKey" } `
    -ContentType "application/json" -Body $body

Write-Host "Cloudflare Worker updated! Open: https://transitx.shwetamalavi26.workers.dev/login"
Write-Host "Keep this window/processes running while tracking buses. Tunnel PID: $($proc.Id)"

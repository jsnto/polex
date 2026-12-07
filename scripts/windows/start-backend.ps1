#requires -Version 5.1
<#
.SYNOPSIS
    Starts the PoleX backend on Windows.
    Prefers Docker Desktop (correct for WOL: host networking).
    Falls back to a local Go build if docker isn't available.

.DESCRIPTION
    Environment variables (optional):
        ADDR            listen address, default ":8080"
        CHECK_INTERVAL  health-check interval, default "10s"

.EXAMPLE
    .\scripts\windows\start-backend.ps1
    $env:ADDR=":9000"; $env:CHECK_INTERVAL="5s"; .\scripts\windows\start-backend.ps1
#>
[CmdletBinding()]
param(
    [string]$Addr = $(if ($env:ADDR) { $env:ADDR } else { ":8080" }),
    [string]$CheckInterval = $(if ($env:CHECK_INTERVAL) { $env:CHECK_INTERVAL } else { "10s" })
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$BackendDir = Join-Path $Root "backend"
$DataDir = Join-Path $BackendDir "data"

function Test-Docker {
    try {
        $null = docker info 2>$null
        return ($LASTEXITCODE -eq 0)
    } catch { return $false }
}

if (Test-Docker) {
    Write-Host "==> Starting backend via docker compose (host networking, WOL-safe)" -ForegroundColor Cyan
    Set-Location $BackendDir
    if (-not (Test-Path $DataDir)) {
        Write-Host "==> Creating data dir"
        New-Item -ItemType Directory -Path $DataDir | Out-Null
    }
    # NOTE: on Windows the container (uid 10001) needs to write to .\data.
    # Docker Desktop file sharing (gRPC-FUSE/WSL2) usually allows this; if the
    # backend fails with permission errors, run this PowerShell as Admin once:
    #   (not strictly required on WSL2-based Docker Desktop)
    docker compose down 2>$null
    # Build stamp (backend/version.go): the image has no .git of its own, so
    # the host says which commit this tree is - stamped into the binary via
    # the GIT_SHA build arg (docker-compose.yml -> main.buildSha) and
    # reported by GET /api/version. "dev" = the readable not-a-real-build
    # fallback when the tree isn't a git checkout.
    try { $env:POLEX_BUILD_SHA = (git -C $Root rev-parse HEAD 2>$null) }
    catch { $env:POLEX_BUILD_SHA = $null }
    if (-not $env:POLEX_BUILD_SHA) { $env:POLEX_BUILD_SHA = "dev" }
    docker compose up --build
}
else {
    if (-not (Get-Command go -ErrorAction SilentlyContinue)) {
        throw "ERROR: docker and go are both unavailable (install Go: https://go.dev/dl)"
    }
    Write-Host "==> docker unavailable, starting backend with local Go build" -ForegroundColor Cyan
    Set-Location $BackendDir
    # Same build stamp as the docker path: commit SHA + build date (UTC)
    # injected with ldflags (GET /api/version reports it; "dev" = the
    # readable not-a-real-build fallback when the tree isn't a git checkout).
    $BuildSha = "dev"
    try { $BuildSha = (git -C $Root rev-parse HEAD 2>$null) } catch { }
    if (-not $BuildSha) { $BuildSha = "dev" }
    $BuildDate = Get-Date -AsUtc -ToString "yyyy-MM-ddTHH:mm:ssZ"
    go build -ldflags "-X main.buildSha=$BuildSha -X main.buildDate=$BuildDate" -o polex-backend.exe .
    $env:ADDR = $Addr
    $env:CHECK_INTERVAL = $CheckInterval
    Write-Host "==> Running .\polex-backend.exe (ADDR=$Addr CHECK_INTERVAL=$CheckInterval)" -ForegroundColor Cyan
    & ".\polex-backend.exe"
}

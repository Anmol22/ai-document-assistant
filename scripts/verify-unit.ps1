<#
.SYNOPSIS
  Construction Verification Command for the walking skeleton (u1).

.DESCRIPTION
  Runs, in order, and stops at the first failure with a non-zero exit code:
    1. mvnw.cmd verify            (format check, unit + integration tests, ArchUnit, coverage floor)
    2. mvnw.cmd -f evaluation/pom.xml verify
                                  (u5: the evaluation module's format check, tests and 80% coverage floor;
                                   needs only a JDK, and gives that separate project a gate)
    3. docker compose up -d --build
    4. readiness wait             (GET a known-missing document until 404, up to 120 s)
    5. scripts/smoke.ps1          (upload sample, wait for ready, ask, check the citation)

  Prerequisites: Docker Desktop running, a filled-in .env, and LM Studio running on the host with the
  chat and embedding models loaded and its server reachable from Docker (see .env.example).
  The API key is read from the environment (API_KEY) or from .env, and is never printed.
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [int]$ReadyTimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Fail([string]$message) {
    Write-Host "verify-unit: FAILED - $message" -ForegroundColor Red
    exit 1
}

function Get-ApiKey {
    if ($env:API_KEY) { return $env:API_KEY }
    $envFile = Join-Path $root '.env'
    if (Test-Path $envFile) {
        foreach ($line in Get-Content $envFile) {
            if ($line -match '^\s*API_KEY\s*=\s*(.+?)\s*$') { return $Matches[1] }
        }
    }
    return $null
}

Write-Host 'verify-unit: [1/5] mvnw.cmd verify'
& (Join-Path $root 'mvnw.cmd') verify
if ($LASTEXITCODE -ne 0) { Fail "mvnw.cmd verify exited with $LASTEXITCODE" }

Write-Host 'verify-unit: [2/5] mvnw.cmd -f evaluation/pom.xml verify'
& (Join-Path $root 'mvnw.cmd') -f (Join-Path $root 'evaluation\pom.xml') verify
if ($LASTEXITCODE -ne 0) { Fail "the evaluation module's verify exited with $LASTEXITCODE" }

Write-Host 'verify-unit: [3/5] docker compose up -d --build'
docker compose up -d --build
if ($LASTEXITCODE -ne 0) { Fail "docker compose up exited with $LASTEXITCODE" }

Write-Host "verify-unit: [4/5] waiting up to $ReadyTimeoutSeconds s for the service"
$apiKey = Get-ApiKey
if (-not $apiKey) { Fail 'API_KEY is not set in the environment or in .env' }
$probe = "$BaseUrl/api/v1/documents/00000000-0000-0000-0000-000000000000"
$deadline = (Get-Date).AddSeconds($ReadyTimeoutSeconds)
$ready = $false
while ((Get-Date) -lt $deadline) {
    $status = & curl.exe -s -o NUL -w '%{http_code}' -H "X-API-Key: $apiKey" $probe
    if ($status -eq '404') { $ready = $true; break }
    $running = docker compose ps --status running --services
    if (-not ($running -contains 'app')) {
        Write-Host 'verify-unit: the app container is not running; its logs follow.'
        docker compose logs app
        Fail 'the app container exited during startup'
    }
    Start-Sleep -Seconds 2
}
if (-not $ready) {
    docker compose logs app
    Fail "the service did not become ready within $ReadyTimeoutSeconds s"
}

Write-Host 'verify-unit: [5/5] smoke check'
& (Join-Path $PSScriptRoot 'smoke.ps1') -BaseUrl $BaseUrl
if ($LASTEXITCODE -ne 0) { Fail "smoke check exited with $LASTEXITCODE" }

Write-Host 'verify-unit: PASSED' -ForegroundColor Green
exit 0

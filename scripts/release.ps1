<#
.SYNOPSIS
  Releases a new version of the document assistant onto the local Docker Compose stack.

.DESCRIPTION
  Seven steps, stopping at the first failure:
    1 preconditions  version form, .env names, Docker answers, LM Studio up (when the app runs), image absent
    2 verify         mvnw.cmd verify, then the evaluation module's verify
    3 build          docker compose build app, tagged doc-assistant:<version> (the old app keeps serving)
    4 backup         stop app, dump the database inside the db container, check it, copy it to backups/
    5 deploy         docker compose up -d --no-build with the new version (db is left alone)
    6 ready          wait up to 120 s for /actuator/health to answer 200 with status UP
    7 smoke          scripts/smoke.ps1

  Exit codes: 0 passed, 1 a step failed, 2 could not start (nothing changed).
  The script never removes a volume or an image, never tags and never pushes. It prints no key or password.

.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File scripts\release.ps1 -Version 0.2.0
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [switch]$AllowRebuild,
    [int]$ReadyTimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$backupDir = Join-Path $root 'backups'
$historyLog = Join-Path $backupDir 'release-history.log'
$script:currentStep = 'preconditions'
$script:previousImage = 'none'
$script:backupFile = 'none'
$script:appStoppedByUs = $false
$originalAppVersion = $env:APP_VERSION

function Say([string]$message) { Write-Host "release: $message" }

function Write-History([string]$result) {
    if (-not (Test-Path $backupDir)) { New-Item -ItemType Directory -Path $backupDir | Out-Null }
    $time = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    Add-Content -Path $historyLog -Encoding Ascii `
        -Value "$time version=$Version previous=$($script:previousImage) backup=$($script:backupFile) result=$result"
}

function Restore-AppVersion {
    if ($null -eq $originalAppVersion) { Remove-Item Env:APP_VERSION -ErrorAction SilentlyContinue }
    else { $env:APP_VERSION = $originalAppVersion }
}

function Show-Rollback {
    Say 'to roll back: docker compose stop app; restore a dump from backups/ if the schema changed;'
    Say "  `$env:APP_VERSION='<previous>'; docker compose up -d   (previous image: $($script:previousImage))"
    Say '  then run scripts\smoke.ps1'
}

# Precondition failures: nothing has changed yet.
function Refuse([string]$reason) {
    Write-Host "release: FAILED - step 1 preconditions: $reason" -ForegroundColor Red
    Restore-AppVersion
    exit 2
}

function Fail([int]$step, [string]$reason) {
    Write-Host "release: FAILED - step $step $($script:currentStep): $reason" -ForegroundColor Red
    if ($script:appStoppedByUs -and $step -eq 4) {
        docker compose start app | Out-Null
        if ($LASTEXITCODE -eq 0) { Say 'the previous app was started again' }
        else { Say 'could not start the previous app again; run: docker compose start app' }
    }
    if ($step -ge 5) { Show-Rollback }
    try { Write-History "failed-step-$step" } catch { Say 'could not write backups/release-history.log' }
    Restore-AppVersion
    exit 1
}

function Read-EnvValue([string]$name) {
    $envFile = Join-Path $root '.env'
    if (-not (Test-Path $envFile)) { return $null }
    foreach ($line in Get-Content $envFile) {
        if ($line -match "^\s*$name\s*=\s*(.*?)\s*$") { return $Matches[1] }
    }
    return $null
}

function Get-Health {
    # Returns @{ Code = <http status>; Body = <parsed JSON or $null> }. curl.exe, so no PowerShell 5.1 quirks.
    $tmp = [System.IO.Path]::GetTempFileName()
    try {
        $code = & curl.exe -s -m 10 -o $tmp -w '%{http_code}' "$BaseUrl/actuator/health"
        if ($LASTEXITCODE -ne 0) { return @{ Code = '000'; Body = $null } }
        $body = $null
        try { $body = Get-Content $tmp -Raw | ConvertFrom-Json } catch { $body = $null }
        return @{ Code = $code; Body = $body }
    } finally {
        Remove-Item $tmp -ErrorAction SilentlyContinue
    }
}

function Get-AppState {
    # The app container's state (running, restarting, exited...) or 'missing'.
    $id = docker compose ps -a -q app
    if ($LASTEXITCODE -ne 0 -or -not $id) { return 'missing' }
    $state = docker inspect -f '{{.State.Status}}' $id
    if ($LASTEXITCODE -ne 0) { return 'missing' }
    return "$state".Trim()
}

# ---------------------------------------------------------------- 1 preconditions
Say '[1/7] preconditions'
if ($Version -notmatch '^\d+\.\d+\.\d+$') { Refuse "version '$Version' is not MAJOR.MINOR.PATCH" }
foreach ($name in 'API_KEY', 'DB_USER', 'DB_PASSWORD') {
    $value = Read-EnvValue $name
    if (-not $value) { Refuse "$name is missing or empty in .env" }
}
docker info | Out-Null
if ($LASTEXITCODE -ne 0) { Refuse 'Docker does not answer; start Docker Desktop' }

if ((Get-AppState) -eq 'running') {
    $health = Get-Health
    if ($health.Body -and $health.Body.components) {
        $lm = $health.Body.components.lmStudio.status
        if ($lm -ne 'UP') { Refuse "the running app reports lmStudio $lm; start LM Studio before releasing" }
    }
}

$existing = docker image ls -q "doc-assistant:$Version"
if ($LASTEXITCODE -ne 0) { Refuse 'docker image ls failed' }
if ($existing) {
    if (-not $AllowRebuild) { Refuse "image doc-assistant:$Version already exists; use a new version or -AllowRebuild" }
    Say "warning: -AllowRebuild replaces the existing image doc-assistant:$Version"
}

try {
    $head = git rev-parse --verify -q HEAD
    if ($LASTEXITCODE -eq 0 -and $head) {
        $dirty = git status --porcelain
        if ($dirty) { Say 'warning: the working tree has uncommitted changes' }
    }
} catch {
    Say 'git not found; skipping the uncommitted-changes check'
}

# ---------------------------------------------------------------- 2 verify
$script:currentStep = 'verify'
Say '[2/7] verify'
& (Join-Path $root 'mvnw.cmd') verify
if ($LASTEXITCODE -ne 0) { Fail 2 "mvnw.cmd verify exited with $LASTEXITCODE" }
& (Join-Path $root 'mvnw.cmd') -f (Join-Path $root 'evaluation\pom.xml') verify
if ($LASTEXITCODE -ne 0) { Fail 2 "the evaluation module's verify exited with $LASTEXITCODE" }

# ---------------------------------------------------------------- 3 build
$script:currentStep = 'build'
Say "[3/7] build doc-assistant:$Version"
$env:APP_VERSION = $Version
docker compose build app
if ($LASTEXITCODE -ne 0) { Fail 3 "docker compose build exited with $LASTEXITCODE" }

# ---------------------------------------------------------------- 4 backup
$script:currentStep = 'backup'
Say '[4/7] backup'
$appId = docker compose ps -a -q app
if ($LASTEXITCODE -eq 0 -and $appId) {
    $img = docker inspect -f '{{.Config.Image}}' $appId
    if ($LASTEXITCODE -eq 0 -and $img) { $script:previousImage = "$img".Trim() }
}

$configJson = docker compose config --format json
if ($LASTEXITCODE -ne 0) { Fail 4 'docker compose config failed' }
$project = ($configJson | Out-String | ConvertFrom-Json).name
$volume = docker volume ls -q --filter "label=com.docker.compose.project=$project" --filter 'label=com.docker.compose.volume=pgdata'
if ($LASTEXITCODE -ne 0) { Fail 4 'docker volume ls failed' }

if (-not $volume) {
    Say 'no database volume yet: first deploy, no backup to take'
} else {
    if ((Get-AppState) -eq 'running') {
        docker compose stop -t 30 app
        if ($LASTEXITCODE -ne 0) { Fail 4 'could not stop app' }
        $script:appStoppedByUs = $true
    }
    docker compose up -d db
    if ($LASTEXITCODE -ne 0) { Fail 4 'could not start db' }
    $dbDeadline = (Get-Date).AddSeconds(60)
    while ($true) {
        $dbId = docker compose ps -q db
        $dbHealth = if ($dbId) { "$(docker inspect -f '{{.State.Health.Status}}' $dbId)".Trim() } else { '' }
        if ($dbHealth -eq 'healthy') { break }
        if ((Get-Date) -gt $dbDeadline) { Fail 4 'db did not become healthy within 60 s' }
        Start-Sleep -Seconds 2
    }

    $stamp = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ')
    $file = "docassistant-$stamp-v$Version.dump"
    if (-not (Test-Path $backupDir)) { New-Item -ItemType Directory -Path $backupDir | Out-Null }

    docker compose cp scripts/release-db.sh db:/tmp/release-db.sh
    if ($LASTEXITCODE -ne 0) { Fail 4 'could not copy the backup helper into db' }
    # A Windows checkout may have given the helper CRLF line endings; sh needs LF.
    docker compose exec -T db sed -i 's/\r$//' /tmp/release-db.sh
    if ($LASTEXITCODE -ne 0) { Fail 4 'could not prepare the backup helper inside db' }
    $lines = docker compose exec -T db sh /tmp/release-db.sh $file
    if ($LASTEXITCODE -ne 0) { Fail 4 'the dump or its check failed inside db' }
    docker compose cp "db:/tmp/$file" "backups/$file"
    if ($LASTEXITCODE -ne 0) { Fail 4 'could not copy the dump out of db' }
    docker compose exec -T db rm -f "/tmp/$file" /tmp/release-db.sh | Out-Null

    $local = Join-Path $backupDir $file
    if (-not (Test-Path $local) -or (Get-Item $local).Length -eq 0) { Fail 4 "backups/$file is missing or empty" }
    $script:backupFile = $file
    Say "backup backups/$file checked ($("$lines".Trim()) entries)"
}

# ---------------------------------------------------------------- 5 deploy
$script:currentStep = 'deploy'
Say "[5/7] deploy doc-assistant:$Version (previous: $($script:previousImage))"
docker compose up -d --no-build
if ($LASTEXITCODE -ne 0) { Fail 5 "docker compose up exited with $LASTEXITCODE" }
$script:appStoppedByUs = $false

# ---------------------------------------------------------------- 6 ready
$script:currentStep = 'ready'
Say "[6/7] waiting up to $ReadyTimeoutSeconds s for health UP"
$deadline = (Get-Date).AddSeconds($ReadyTimeoutSeconds)
$restartingSince = $null
$lastReport = ''
while ($true) {
    $health = Get-Health
    if ($health.Code -eq '200' -and $health.Body -and $health.Body.status -eq 'UP') { break }
    if ($health.Body -and $health.Body.components) {
        $notUp = @()
        foreach ($p in $health.Body.components.PSObject.Properties) {
            if ($p.Value.status -ne 'UP') { $notUp += $p.Name }
        }
        $lastReport = "$($health.Body.status) (not up: $($notUp -join ', '))"
    }
    $state = Get-AppState
    if ($state -eq 'restarting') {
        if (-not $restartingSince) { $restartingSince = Get-Date }
        elseif (((Get-Date) - $restartingSince).TotalSeconds -gt 20) {
            Fail 6 'app keeps restarting; see docker compose logs app'
        }
    } elseif ($state -ne 'running') {
        Fail 6 "app is $state; see docker compose logs app"
    } else {
        $restartingSince = $null
    }
    if ((Get-Date) -gt $deadline) {
        if ($lastReport) { Fail 6 "not ready within $ReadyTimeoutSeconds s: $lastReport" }
        Fail 6 "no health answer within $ReadyTimeoutSeconds s; see docker compose logs app"
    }
    Start-Sleep -Seconds 2
}
Say 'health is UP'

# ---------------------------------------------------------------- 7 smoke
$script:currentStep = 'smoke'
Say '[7/7] smoke'
& (Join-Path $PSScriptRoot 'smoke.ps1') -BaseUrl $BaseUrl
if ($LASTEXITCODE -ne 0) { Fail 7 "smoke check exited with $LASTEXITCODE" }

Write-History 'passed'
Restore-AppVersion
Write-Host "release: PASSED - $Version" -ForegroundColor Green
Say "previous image: $($script:previousImage); backup: $($script:backupFile)"
Say "to tag this release yourself: git tag v$Version"
Say 'before or after tagging, run scripts\evaluate.ps1 on a quiet machine'
exit 0

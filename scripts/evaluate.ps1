<#
.SYNOPSIS
  The evaluation command (u5; twin of scripts/evaluate.sh). Not part of mvnw verify.

.DESCRIPTION
  Builds the evaluation runner (evaluation/pom.xml, the module's own tests are skipped here because its
  `verify` already ran them), starts it against the running stack, and exits with the program's status:
    0  PASS          NFR1, NFR3 and NFR4 all met
    1  FAIL          the run completed and at least one check failed (a finding about answers or speed)
    2  COULD NOT RUN a setup problem or an unexpected failure; no verdict is printed

  Needs: the stack up (docker compose up -d --build), LM Studio running with the chat and embedding models
  loaded, and a quiet machine, because the questions compete for the chat model.

  The API key is read from the environment (API_KEY) or from the uncommitted .env, handed to the program
  through its process environment (never on the command line) and never printed.
  BASE_URL (default http://127.0.0.1:8080), READY_TIMEOUT (seconds, default 600) and QUESTION_TIMEOUT
  (seconds, default 90) are passed through from the environment.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Fail([string]$message) {
    Write-Host "evaluate: FAILED - $message" -ForegroundColor Red
    exit 2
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

$apiKey = Get-ApiKey
if (-not $apiKey) { Fail 'API_KEY is not set in the environment or in .env' }
$env:API_KEY = $apiKey

Write-Host 'evaluate: building the runner'
& (Join-Path $root 'mvnw.cmd') -f (Join-Path $root 'evaluation\pom.xml') -q -DskipTests package
if ($LASTEXITCODE -ne 0) { Fail "the runner build exited with $LASTEXITCODE" }

$jar = Join-Path $root 'evaluation\target\evaluation-runner.jar'
if (-not (Test-Path $jar)) { Fail "the runner jar was not built at $jar" }

$java = 'java'
if ($env:JAVA_HOME) { $java = Join-Path $env:JAVA_HOME 'bin\java.exe' }

Write-Host 'evaluate: running'
& $java -jar $jar
exit $LASTEXITCODE

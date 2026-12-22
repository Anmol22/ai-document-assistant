<#
.SYNOPSIS
  Smoke check of a running stack (twin of scripts/smoke.sh).

.DESCRIPTION
  Uploads samples/skeleton-sample.pdf, polls until its status is "ready" (up to 300 s), asks
  "When is the Aurora project launch date?" and checks that a citation names skeleton-sample.pdf
  page 2. Prints the question's client-side duration. Then checks that the document list contains
  the sample and deletes it (204) when this run uploaded it, so the run leaves nothing behind; a sample
  that was already in the library is left in place. Exits non-zero on any failure.
  The API key is read from the environment (API_KEY) or from .env, and is never printed. It never goes on
  a curl command line: curl reads the header from a temporary config file that is deleted at the end.
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [int]$ReadyTimeoutSeconds = 300
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$sample = Join-Path $root 'samples\skeleton-sample.pdf'
$question = 'When is the Aurora project launch date?'

$script:curlConfig = $null
$script:uploadedId = $null

function Remove-UploadedSample {
    # Deletes the sample only when this run uploaded it (HTTP 202). Returns the HTTP status, or '' if skipped.
    if (-not $script:uploadedId -or -not $script:curlConfig) { return '' }
    $id = $script:uploadedId
    $script:uploadedId = $null
    return (& curl.exe -s -K $script:curlConfig -o NUL -w "%{http_code}" -X DELETE "$BaseUrl/api/v1/documents/$id")
}

function Remove-CurlConfig {
    if ($script:curlConfig) { Remove-Item $script:curlConfig -ErrorAction SilentlyContinue; $script:curlConfig = $null }
}

function Fail([string]$message) {
    Write-Host "smoke: FAILED - $message" -ForegroundColor Red
    try { [void](Remove-UploadedSample) } catch { }
    Remove-CurlConfig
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

$apiKey = Get-ApiKey
if (-not $apiKey) { Fail 'API_KEY is not set in the environment or in .env' }
if (-not (Test-Path $sample)) { Fail "sample PDF not found at $sample" }
$headers = @{ 'X-API-Key' = $apiKey }

# The key header goes to curl through a config file (ASCII, with \ and " escaped), never on the command line.
$script:curlConfig = [System.IO.Path]::GetTempFileName()
$escapedKey = $apiKey.Replace('\', '\\').Replace('"', '\"')
[System.IO.File]::WriteAllText($script:curlConfig, "header = `"X-API-Key: $escapedKey`"`n", [System.Text.Encoding]::ASCII)

# Windows PowerShell 5.1 has no multipart support in Invoke-RestMethod, so the upload uses curl.exe.
# The last output line is the HTTP status. A 409 means an earlier run left the sample behind (u3 duplicate
# detection): the smoke check then uses that document and deletes it at the end.
Write-Host 'smoke: uploading samples/skeleton-sample.pdf'
$uploadOut = & curl.exe -s -K $script:curlConfig -w "`n%{http_code}" -F "file=@$sample;type=application/pdf" "$BaseUrl/api/v1/documents"
if ($LASTEXITCODE -ne 0) { Fail "upload failed (curl exit $LASTEXITCODE)" }
$uploadLines = @($uploadOut)
$uploadStatus = $uploadLines[-1].Trim()
$uploadBody = ($uploadLines[0..($uploadLines.Count - 2)] -join "`n") | ConvertFrom-Json
if ($uploadStatus -eq '202') {
    $document = $uploadBody
    $script:uploadedId = $document.id
} elseif ($uploadStatus -eq '409' -and $uploadBody.existingDocumentId) {
    Write-Host "smoke: the sample is already in the library as $($uploadBody.existingDocumentId); reusing it, and it will be left in place"
    $document = Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/documents/$($uploadBody.existingDocumentId)" -Headers $headers
} else {
    Fail "upload returned HTTP $uploadStatus"
}
if (-not $document.id) { Fail 'upload response has no document id' }
Write-Host "smoke: document $($document.id) accepted"

$deadline = (Get-Date).AddSeconds($ReadyTimeoutSeconds)
$current = $document
$status = $document.status
while ($status -ne 'ready') {
    if ($status -eq 'failed') { Fail "ingestion failed: $($current.failureReason)" }
    if ((Get-Date) -gt $deadline) { Fail "document not ready within $ReadyTimeoutSeconds s (status $status)" }
    Start-Sleep -Seconds 2
    $current = Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/documents/$($document.id)" -Headers $headers
    $status = $current.status
}
Write-Host 'smoke: document is ready'

$body = @{ question = $question } | ConvertTo-Json
$watch = [System.Diagnostics.Stopwatch]::StartNew()
$answer = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/questions" -Headers $headers `
    -ContentType 'application/json' -Body $body
$watch.Stop()
Write-Host ("smoke: question answered in {0} ms" -f $watch.ElapsedMilliseconds)

if (-not $answer.answered) { Fail 'the service did not answer the known question' }
$hit = $answer.citations | Where-Object { $_.fileName -eq 'skeleton-sample.pdf' -and $_.page -eq 2 }
if (-not $hit) {
    $cited = ($answer.citations | ForEach-Object { "$($_.fileName) p$($_.page)" }) -join ', '
    Fail "no citation of skeleton-sample.pdf page 2 (cited: $cited)"
}
Write-Host 'smoke: the answer cites skeleton-sample.pdf page 2'

# u3 library management: the sample is listed, then deleted, so the smoke run leaves nothing behind.
$library = @(Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/documents" -Headers $headers)
if (-not ($library | Where-Object { $_.id -eq $document.id })) { Fail "the document list does not contain $($document.id)" }
Write-Host "smoke: the document list contains $($document.id)"

if ($script:uploadedId) {
    $deleteStatus = Remove-UploadedSample
    if ($deleteStatus -ne '204') { Fail "delete returned HTTP $deleteStatus, expected 204" }
    Write-Host "smoke: document $($document.id) deleted"
} else {
    Write-Host 'smoke: the sample was already in the library; left in place'
}
Remove-CurlConfig

Write-Host 'smoke: PASSED - cited answer, listed and cleaned up' -ForegroundColor Green
exit 0

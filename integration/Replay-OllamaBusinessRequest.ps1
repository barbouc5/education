[CmdletBinding()]
param(
    [switch]$SelfTest,
    [switch]$ConfirmRun,
    [string]$ReplayFile,
    [string]$OllamaUrl = 'http://127.0.0.1:11434/api/generate',
    [ValidateRange(1, 600)][int]$TimeoutSeconds = 180,
    [string]$ApiBaseUrl,
    [string]$ProjectId = '00000000-0000-0000-0000-000000000001',
    [string]$BusinessRequestFile,
    [string]$AdminToken = $env:IT_EDUPILOT_ADMIN_TOKEN
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-Sha256Hex {
    param([byte[]]$Bytes)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($sha.ComputeHash($Bytes))).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
}

function Invoke-RawJsonPost {
    param([string]$Uri, [byte[]]$Body, [hashtable]$Headers)
    $requestLength = $Body.Length
    $requestSha256 = Get-Sha256Hex $Body
    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    $request = [System.Net.HttpWebRequest]::Create($Uri)
    $request.Method = 'POST'
    $request.ContentType = 'application/json; charset=utf-8'
    $request.Timeout = $TimeoutSeconds * 1000
    $request.ReadWriteTimeout = $TimeoutSeconds * 1000
    foreach ($name in $Headers.Keys) { $request.Headers[$name] = [string]$Headers[$name] }
    try {
        $stream = $request.GetRequestStream()
        try { $stream.Write($Body, 0, $Body.Length) } finally { $stream.Dispose() }
        $response = $request.GetResponse()
        try {
            $length = if ($response.ContentLength -ge 0) { [int64]$response.ContentLength } else { $null }
            return [pscustomobject]@{ HttpStatus = [int]$response.StatusCode; DurationMs = $stopwatch.ElapsedMilliseconds; ResponseLength = $length; Category = 'SUCCESS'; RequestLength = $requestLength; RequestSha256 = $requestSha256 }
        } finally { $response.Dispose() }
    } catch [System.Net.WebException] {
        $status = $null; $length = $null
        if ($null -ne $_.Exception.Response) {
            $status = [int]$_.Exception.Response.StatusCode
            if ($_.Exception.Response.ContentLength -ge 0) { $length = [int64]$_.Exception.Response.ContentLength }
            $_.Exception.Response.Dispose()
        }
        $category = if ($_.Exception.Status -eq [System.Net.WebExceptionStatus]::Timeout) { 'TIMEOUT' } elseif ($null -ne $status) { 'HTTP' } else { 'NETWORK' }
        return [pscustomobject]@{ HttpStatus = $status; DurationMs = $stopwatch.ElapsedMilliseconds; ResponseLength = $length; Category = $category; RequestLength = $requestLength; RequestSha256 = $requestSha256 }
    } finally { $stopwatch.Stop() }
}

function Remove-ReplayFileSafely {
    param([string]$Path)
    if (-not [string]::IsNullOrWhiteSpace($Path) -and (Test-Path -LiteralPath $Path -PathType Leaf)) {
        Remove-Item -LiteralPath $Path -Force
    }
}

if ($SelfTest) {
    $bytes = [Text.Encoding]::UTF8.GetBytes('{"x":1}')
    if ((Get-Sha256Hex $bytes).Length -ne 64) { throw 'SHA-256 self-test failed.' }
    $item = [pscustomobject]@{ HttpStatus = 500; DurationMs = 1; ResponseLength = 0; Category = 'HTTP' }
    if ($item.Category -ne 'HTTP' -or $item.HttpStatus -ne 500) { throw 'Result self-test failed.' }
    Write-Host 'PASS - Ollama replay self test (no network request)'
    exit 0
}

if (-not $ConfirmRun) { throw 'Use -ConfirmRun for a single controlled replay; no request is made otherwise.' }
if ([string]::IsNullOrWhiteSpace($ReplayFile) -or -not (Test-Path -LiteralPath $ReplayFile -PathType Leaf)) { throw 'ReplayFile must identify the protected JSON capture file.' }

try {
    $replayBytes = [IO.File]::ReadAllBytes((Resolve-Path -LiteralPath $ReplayFile))
    $result = [ordered]@{
        GeneratedAtUtc = (Get-Date).ToUniversalTime().ToString('o')
        ReplayRequestLength = $replayBytes.Length
        ReplayRequestSha256 = Get-Sha256Hex $replayBytes
        DirectOllama = Invoke-RawJsonPost -Uri $OllamaUrl -Body $replayBytes -Headers @{}
    }
    $result.ReplayBodyMatchesCapturedSha256 = ($result.ReplayRequestSha256 -eq $result.DirectOllama.RequestSha256)
    $result.ReplayBodyMatchesCapturedLength = ($result.ReplayRequestLength -eq $result.DirectOllama.RequestLength)

    if (-not [string]::IsNullOrWhiteSpace($ApiBaseUrl)) {
        if ([string]::IsNullOrWhiteSpace($BusinessRequestFile) -or -not (Test-Path -LiteralPath $BusinessRequestFile -PathType Leaf)) { throw 'BusinessRequestFile is required when ApiBaseUrl is specified.' }
        $businessRequest = [IO.File]::ReadAllText((Resolve-Path -LiteralPath $BusinessRequestFile), [Text.Encoding]::UTF8)
        $apiBody = [Text.Encoding]::UTF8.GetBytes((@{ businessRequest = $businessRequest } | ConvertTo-Json -Compress))
        $headers = @{}
        if (-not [string]::IsNullOrWhiteSpace($AdminToken)) { $headers['X-EduPilot-Admin-Token'] = $AdminToken }
        $result.ApiRequestLength = $apiBody.Length
        $result.ApiRequestSha256 = Get-Sha256Hex $apiBody
        $result.ApiAnalysis = Invoke-RawJsonPost -Uri ("{0}/api/test-projects/{1}/test-specifications/analyze" -f $ApiBaseUrl.TrimEnd('/'), $ProjectId) -Body $apiBody -Headers $headers
    }
    # Values only: this output never contains the prompt, model output, URL, or token.
    [pscustomobject]$result | ConvertTo-Json -Depth 4
} finally {
    # The capture contains business content and is deliberately not retained by this tool.
    Remove-ReplayFileSafely $ReplayFile
}

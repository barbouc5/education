# Windows PowerShell 5.1. Opt-in real Ollama call only; no Docker, API preview or database access.
[CmdletBinding()]
param([ValidateRange(1, 20)][int]$Trials = 5)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$compose = Get-Content -LiteralPath (Join-Path $root 'docker-compose.ollama-lab.yml') -Raw
$urlMatch = [regex]::Match($compose, '(?m)^\s+OLLAMA_API_URL:\s*(\S+)\s*$')
$modelMatch = [regex]::Match($compose, '(?m)^\s+OLLAMA_MODEL:\s*(\S+)\s*$')
if (-not $urlMatch.Success -or -not $modelMatch.Success) { throw 'Lab Ollama settings not found.' }
if ($urlMatch.Groups[1].Value -ne 'http://host.docker.internal:11434/api/generate' -or
    $modelMatch.Groups[1].Value -ne 'gemma2:2b') { throw 'Lab configuration changed: review this test first.' }
if (-not [regex]::IsMatch($compose, '(?m)^\s+BUSINESS_RAG_ENABLED:\s*"false"\s*$')) { throw 'Lab RAG configuration changed: review this test first.' }
# Same host Ollama, addressed from Windows rather than a Docker container.
$url = 'http://127.0.0.1:11434/api/generate'
$model = $modelMatch.Groups[1].Value
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) { throw 'Maven and JDK 21 are required on this host.' }
$parent = Join-Path $root 'integration/reports/ollama-pipeline'
New-Item -ItemType Directory -Force -Path $parent | Out-Null
$batch = Join-Path $parent ((Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ') + '-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $batch | Out-Null
function Get-ReportValue($Object, [string]$Name) {
    if ($null -ne $Object) {
        $property = $Object.PSObject.Properties[$Name]
        if ($null -ne $property) { return $property.Value }
    }
    return $null
}
$results = @()
# No env-file/secret loading. Run only the explicitly opted-in test.
Push-Location $root
try {
    for ($trial = 1; $trial -le $Trials; $trial++) {
        $output = Join-Path $batch ('trial-' + $trial)
        & mvn '-f' 'EduPilot-ai/pom.xml' '-Dtest=OllamaBusinessUnderstandingLabTest' `
            '-Dedupilot.lab.ollama.enabled=true' "-Dedupilot.lab.ollama.url=$url" `
            "-Dedupilot.lab.ollama.model=$model" "-Dedupilot.lab.ollama.output=$output" 'test'
        $testExit = $LASTEXITCODE
        $reportPath = Join-Path $output 'report.json'
        $category = 'HARNESS_ERROR'
        $outcome = 'NO_REPORT'
        if (Test-Path -LiteralPath $reportPath) {
            $report = Get-Content -LiteralPath $reportPath -Raw -Encoding UTF8 | ConvertFrom-Json
            $outcome = Get-ReportValue $report 'outcome'
            $validation = Get-ReportValue $report 'businessValidation'
            $issueCodes = @(Get-ReportValue $validation 'issues' | ForEach-Object { Get-ReportValue $_ 'code' })
            if ($issueCodes -contains 'BUSINESS_REQUIREMENT_OMITTED') { $category = 'OMISSION_BLOCKED' }
            elseif ($issueCodes -contains 'BUSINESS_REQUIREMENT_AMBIGUOUS') { $category = 'AMBIGUOUS_BLOCKED' }
            elseif ((Get-ReportValue $report 'transport') -ne 'PASS') { $category = 'TRANSPORT_ERROR' }
            elseif ((Get-ReportValue $report 'businessSchema') -ne 'PASS') { $category = 'FORMAT_OR_SCHEMA_ERROR' }
            elseif ((Get-ReportValue $validation 'status') -ne 'COMPLETE') { $category = 'BUSINESS_VALIDATION_REFUSED' }
            elseif ((Get-ReportValue (Get-ReportValue $report 'mapping') 'status') -ne 'MAPPED') { $category = 'MAPPING_REFUSED' }
            elseif ((Get-ReportValue (Get-ReportValue $report 'assembly') 'status') -ne 'ASSEMBLED') { $category = 'ASSEMBLY_REFUSED' }
            elseif ($outcome -ne 'ASSEMBLED') { $category = 'EXPECTATION_MISMATCH' }
            elseif ($testExit -eq 0) { $category = 'COMPLETE' }
        }
        $results += [pscustomobject]@{ Trial = $trial; Category = $category; Outcome = $outcome; MavenExitCode = $testExit; Report = $reportPath }
        # Continue semantic refusals for measurement; stop on infrastructure failure.
        if ($category -in @('TRANSPORT_ERROR', 'HARNESS_ERROR')) { break }
    }
    $counts = @($results | Group-Object Category | ForEach-Object { [pscustomobject]@{ Category = $_.Name; Count = $_.Count } })
    $summary = [pscustomobject]@{ RequestedTrials = $Trials; ExecutedTrials = $results.Count; Model = $model;
        Temperature = 0; Results = $results; Counts = $counts; GeneralReliabilityEstablished = $false }
    $summary | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $batch 'summary.json') -Encoding UTF8
    $results | Format-Table Trial, Category, MavenExitCode -AutoSize
    Write-Host "Captures and aggregate report: $batch"
    if (@($results | Where-Object { $_.Category -ne 'COMPLETE' }).Count -gt 0) {
        throw 'Some trials failed or were refused. Inspect summary.json before any correction.'
    }
} finally {
    Pop-Location
}

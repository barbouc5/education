[CmdletBinding()]
param(
    [string]$ApiBaseUrl = 'http://localhost:18082',
    [string]$AdminToken = $env:IT_EDUPILOT_ADMIN_TOKEN,
    [switch]$SkipCatalogSetup
)

# Prepared test only. It performs mutations exclusively against the integration
# API endpoint; it never opens a database connection or references active volumes.
$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($AdminToken)) { throw 'IT_EDUPILOT_ADMIN_TOKEN doit être fourni dans le processus, sans l’afficher.' }
$headers = @{ 'X-EduPilot-Admin-Token' = $AdminToken }
$projectId = '00000000-0000-0000-0000-000000000001'
$environmentId = '00000000-0000-0000-0000-000000000101'

function Invoke-ItApi {
    param([string]$Method, [string]$Path, [object]$Body, [int[]]$Expected = @(200))
    $request = @{ Method = $Method; Uri = "$ApiBaseUrl$Path"; Headers = $headers; ErrorAction = 'Stop' }
    if ($null -ne $Body) { $request.ContentType = 'application/json'; $request.Body = ($Body | ConvertTo-Json -Depth 12 -Compress) }
    try { return Invoke-RestMethod @request }
    catch {
        $response = $_.Exception.Response
        $status = if ($null -ne $response) { [int]$response.StatusCode } else { 0 }
        if ($Expected -contains $status) { return $null }
        throw "Échec API $Method $Path : HTTP $status"
    }
}
function Assert-ItRejected {
    param([string]$Method, [string]$Path, [object]$Body, [int]$ExpectedStatus)
    try {
        Invoke-ItApi $Method $Path $Body | Out-Null
    } catch {
        if ($_.Exception.Message -match "HTTP $ExpectedStatus$") { return }
        throw
    }
    throw "La requête $Method $Path aurait dû être refusée avec HTTP $ExpectedStatus."
}
function Wait-ItApiReady {
    for ($i = 0; $i -lt 45; $i++) {
        try { Invoke-ItApi GET '/api/test-projects' $null | Out-Null; return } catch { Start-Sleep -Seconds 2 }
    }
    throw 'AI n’est pas prêt après 90 secondes.'
}
function Wait-ItExecution {
    param([string]$ExecutionId)
    for ($i = 0; $i -lt 40; $i++) {
        $execution = Invoke-ItApi GET "/api/test-projects/$projectId/robot-executions/$ExecutionId" $null
        if ($execution.status -in @('PASSED','FAILED','ERROR','TIMED_OUT','UNKNOWN')) { return $execution }
        Start-Sleep -Seconds 2
        Invoke-ItApi POST "/api/test-projects/$projectId/robot-executions/$ExecutionId/refresh" $null | Out-Null
    }
    throw "Timeout d’observation de l’exécution $ExecutionId"
}

Wait-ItApiReady
$catalog = Invoke-ItApi GET "/api/test-projects/$projectId/robot-catalog" $null
if (-not $SkipCatalogSetup) {
    $version = [long]$catalog.configurationVersion
    Invoke-ItApi POST "/api/test-projects/$projectId/robot-catalog/certify" @{ expectedConfigurationVersion = $version } | Out-Null
    Invoke-ItApi POST "/api/test-projects/$projectId/robot-catalog/physical-proof" @{ expectedConfigurationVersion = $version } | Out-Null
    Invoke-ItApi POST "/api/test-projects/$projectId/robot-catalog/validate" @{ expectedConfigurationVersion = $version } | Out-Null
    Invoke-ItApi POST "/api/test-projects/$projectId/robot-catalog/activate" @{ expectedConfigurationVersion = $version } | Out-Null
}

$passedPlan = @{ schemaVersion = '1.0'; name = 'IT page cours valide'; steps = @(
    @{ keyword = 'Aller a la page EduPilot'; arguments = @('/cours') },
    @{ keyword = 'Verifier le shell EduPilot'; arguments = @() },
    @{ keyword = 'Verifier le titre de page'; arguments = @('Cours') }
) } | ConvertTo-Json -Depth 8 -Compress
$failedPlan = @{ schemaVersion = '1.0'; name = 'IT titre volontairement invalide'; steps = @(
    @{ keyword = 'Aller a la page EduPilot'; arguments = @('/cours') },
    @{ keyword = 'Verifier le titre de page'; arguments = @('__EDUPILOT_IT_TITRE_ABSENT__') }
) } | ConvertTo-Json -Depth 8 -Compress

$scenario = Invoke-ItApi POST "/api/test-projects/$projectId/scenarios" @{ businessName='IT lifecycle'; businessDescription='Scénario isolé PASSED'; planJson=$passedPlan }
$versions = Invoke-ItApi GET "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions" $null
$v1 = $versions | Where-Object { $_.versionNumber -eq 1 } | Select-Object -First 1
Invoke-ItApi POST "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions/$($v1.id)/publish" $null | Out-Null
$key = [guid]::NewGuid().ToString('N')
$execution = Invoke-ItApi POST "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions/$($v1.id)/executions" @{ environmentId=$environmentId; idempotencyKey=$key }
$passed = Wait-ItExecution $execution.id
if ($passed.status -ne 'PASSED') { throw "Le scénario PASSED a retourné $($passed.status)." }
$reports = Invoke-ItApi GET "/api/test-projects/$projectId/robot-executions/$($execution.id)/reports" $null
if (($reports | Measure-Object).Count -lt 3) { throw 'Les métadonnées report.html, log.html et output.xml sont incomplètes.' }

$v2 = Invoke-ItApi POST "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions" @{ baseVersionId=$v1.id; businessDescription='Version V2 en erreur attendue'; planJson=$failedPlan }
# V1 remains published and immutable; V2 must not be executable while DRAFT.
Assert-ItRejected POST "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions/$($v2.id)/executions" @{ environmentId=$environmentId; idempotencyKey=([guid]::NewGuid().ToString('N')) } 409
Invoke-ItApi POST "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions/$($v2.id)/publish" $null | Out-Null
$failedExecution = Invoke-ItApi POST "/api/test-projects/$projectId/scenarios/$($scenario.id)/versions/$($v2.id)/executions" @{ environmentId=$environmentId; idempotencyKey=([guid]::NewGuid().ToString('N')) }
$failed = Wait-ItExecution $failedExecution.id
if ($failed.status -ne 'FAILED') { throw "Le scénario FAILED a retourné $($failed.status)." }

[pscustomobject]@{ projectId=$projectId; environmentId=$environmentId; scenarioId=$scenario.id; publishedVersionId=$v1.id; failedVersionId=$v2.id; passedExecutionId=$execution.id; failedExecutionId=$failedExecution.id } |
    ConvertTo-Json | Set-Content -LiteralPath (Join-Path $PSScriptRoot '.state.json') -Encoding utf8
Write-Host 'Cycle de scénario isolé réussi : PASSED, FAILED, rapports et V2 immuable vérifiés.'

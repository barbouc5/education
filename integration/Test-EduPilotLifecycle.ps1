# Executes the entry point against synthetic files and mocked Docker/HTTP commands.
# No container, real .env, secret, database or model is accessed.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('edupilot-lifecycle-' + [guid]::NewGuid().ToString('N'))
$testIntegration = Join-Path $fixture 'integration'
[IO.Directory]::CreateDirectory($testIntegration) | Out-Null
foreach ($file in @('EduPilot.ps1','EduPilot.Secrets.psm1','Initialize-ITDesignKey.ps1','Test-EduPilotDev.ps1')) {
    [IO.File]::Copy((Join-Path $PSScriptRoot $file), (Join-Path $testIntegration $file))
}
# Key-generator boundary fixture; no attestation or real key pair is fabricated.
[IO.File]::WriteAllText((Join-Path $testIntegration 'Generate-Test-CertificationKeys.ps1'), @'
param([string]$OutputDirectory)
[IO.File]::WriteAllText((Join-Path $OutputDirectory 'runner-ed25519-private.der'), 'synthetic-fixture-not-a-key')
[IO.File]::WriteAllText((Join-Path $OutputDirectory 'runner-ed25519-public.der'), 'synthetic-fixture-not-a-key')
'@)
$global:ITLifecycleCalls = [Collections.Generic.List[string]]::new()
$global:ITLifecycleVolumes = @()
$global:ITLifecycleHttp = [Collections.Generic.List[string]]::new()
$global:ITLifecycleCreateStatus = 201
$global:ITLifecycleNewProject = '00000000-0000-0000-0000-000000000077'
function global:docker {
    $global:LASTEXITCODE = 0
    $call = $args -join ' '
    $global:ITLifecycleCalls.Add($call)
    if ($call -like 'volume ls*') { return $global:ITLifecycleVolumes }
    if ($call -like 'info*') { return 'synthetic-engine' }
    if ($call -like 'compose*ps*--all*--format json') {
        $records = @('postgres','api','web','robot-runner','ai','test-web') | ForEach-Object {
            @{Service=$_; State='running'; Health='healthy'}
        }
        return ($records | ConvertTo-Json -Compress)
    }
}
function global:Invoke-RestMethod {
    param($Uri, $TimeoutSec, $Method)
    if ($Uri -like '*/api/security/me?projectId=*') {
        return [pscustomobject]@{userId='00000000-0000-0000-0000-000000000002'; authenticationMode='LOCAL'; projectId=($Uri -split 'projectId=')[1]; permissions=@('PROJECT_ACCESS'); actions=@('PROJECT_READ')}
    }
    if ($Uri -like '*/api/tags') { return [pscustomobject]@{models=@(@{name='gemma2:2b'})} }
    if ($Uri -like '*/robot-catalog/*eligibility') { return [pscustomobject]@{eligible=$true; status='ELIGIBLE'; projectId=($Uri -split '/api/test-projects/')[1].Split('/')[0]; configurationVersion=1; message='fixture'} }
    throw 'Unexpected HTTP call in lifecycle fixture.'
}
function global:Invoke-WebRequest {
    param($Uri, $TimeoutSec, [switch]$UseBasicParsing, $Method, $ContentType, $Body)
    $global:ITLifecycleHttp.Add("$Method $Uri")
    if ($Uri -eq 'http://127.0.0.1:14201/') { return [pscustomobject]@{StatusCode=200} }
    $status = 201
    if ($Uri -eq 'http://127.0.0.1:14300/api/test-projects' -and $Method -eq 'Post') {
        $status = $global:ITLifecycleCreateStatus
        $payload = @{id=$global:ITLifecycleNewProject; robotConfigured=$true}
    } elseif ($Uri -like '*/deterministic-previews' -or $Uri -like '*/test-specifications/previews') {
        $projectId = ($Uri -split '/api/test-projects/')[1].Split('/')[0]
        $request = [Text.Encoding]::UTF8.GetString($Body) | ConvertFrom-Json
        if ($Uri -like '*/deterministic-previews') {
            $route = $request.steps[0].parameters.route; $title = $request.steps[1].parameters.expectedTitle
        } else {
            $route = '/eleves'; $title = '"\u00e9l\u00e8ves"' | ConvertFrom-Json
            if ($request.businessRequest -like '*cours*') { $route = '/cours'; $title = 'Cours' }
        }
        $assembly = @{status='ASSEMBLED';plan=@{steps=@(@{keyword='Aller a la page EduPilot'; arguments=@($route)},@{keyword='Verifier le titre de page'; arguments=@($title)})}}
        $payload = @{projectId=$projectId; generationMode='DETERMINISTIC'; previewId='fixture-preview'; expiresAt='fixture'; validation=@{status='VALID'}; assembly=$assembly; robotPlanAssembly=$assembly; analysis=@{generationAllowed=$true}}
    } else { throw 'Unexpected HTTP write in lifecycle fixture.' }
    $json = $payload | ConvertTo-Json -Depth 10 -Compress
    return [pscustomobject]@{StatusCode=$status; Content=$json; RawContentStream=[IO.MemoryStream]::new([Text.Encoding]::UTF8.GetBytes($json))}
}

$script:checks = 0
function Assert-Lifecycle([bool]$Condition) {
    if (-not $Condition) { throw 'Lifecycle fixture assertion failed.' }
    $script:checks++
}
try {
    $entry = Join-Path $testIntegration 'EduPilot.ps1'
    & $entry -Command Start
    $global:ITLifecycleVolumes = @('edupilot-it-postgres','edupilot-it-suites','edupilot-it-resources','edupilot-it-results')
    Assert-Lifecycle (@($global:ITLifecycleCalls | Where-Object { $_ -like 'volume create *' }).Count -eq 4)
    $hmac = Join-Path $fixture '.edupilot-secrets/integration/dev-design-hmac/edupilot.robot.deterministic-preview.integrity-key'
    $originalKeyHash = (Get-FileHash $hmac).Hash
    $envPath = Join-Path $testIntegration '.env.integration'
    $originalEnvHash = (Get-FileHash $envPath).Hash
    $global:ITLifecycleCalls.Clear()
    & $entry -Command Start
    Assert-Lifecycle ((Get-FileHash $hmac).Hash -eq $originalKeyHash)
    Assert-Lifecycle ((Get-FileHash $envPath).Hash -eq $originalEnvHash)
    Assert-Lifecycle (@($global:ITLifecycleCalls | Where-Object { $_ -like 'volume create *' }).Count -eq 0)
    Assert-Lifecycle (@($global:ITLifecycleCalls | Where-Object { $_ -like 'compose*up*--wait*--build' }).Count -eq 1)
    $global:ITLifecycleCalls.Clear()
    & $entry -Command Update
    $validation = @($global:ITLifecycleCalls | Where-Object { $_ -like '*migration-command=validate*' })
    Assert-Lifecycle ($validation.Count -eq 1)
    Assert-Lifecycle ((Get-FileHash $hmac).Hash -eq $originalKeyHash)
    $global:ITLifecycleCalls.Clear()
    & $entry -Command Verify
    Assert-Lifecycle (@($global:ITLifecycleCalls | Where-Object { $_ -match '\b(up|build|run|create|stop)\b' }).Count -eq 0)
    $global:ITLifecycleHttp.Clear()
    & $entry -Command Verify -Functional -MultiProject
    Assert-Lifecycle (@($global:ITLifecycleHttp | Where-Object { $_ -eq 'Post http://127.0.0.1:14300/api/test-projects' }).Count -eq 1)
    Assert-Lifecycle (@($global:ITLifecycleHttp | Where-Object { $_ -like "Post */$($global:ITLifecycleNewProject)/*previews" }).Count -eq 4)
    Assert-Lifecycle (@($global:ITLifecycleHttp | Where-Object { $_ -match '/scenarios|from-preview|from-deterministic-preview' }).Count -eq 0)
    Assert-Lifecycle ((Get-FileHash $hmac).Hash -eq $originalKeyHash)
    $refused = $false
    try { & $entry -Command Verify -MultiProject } catch { $refused = $_.Exception.Message -eq 'MULTIPROJECT_REQUIRES_VERIFY_FUNCTIONAL' }
    Assert-Lifecycle $refused
    $global:ITLifecycleCreateStatus = 200
    $refused = $false
    try { & $entry -Command Verify -Functional -MultiProject } catch { $refused = $_.Exception.Message -eq 'MULTIPROJECT_CREATE_EXPECTED_201' }
    Assert-Lifecycle $refused
    [IO.File]::Delete($hmac)
    $global:ITLifecycleCalls.Clear()
    $refused = $false
    try { & $entry -Command Start } catch { $refused = $_.Exception.Message.StartsWith('Missing IT HMAC key') }
    Assert-Lifecycle $refused
    Assert-Lifecycle (-not (Test-Path $hmac))
    Assert-Lifecycle (@($global:ITLifecycleCalls | Where-Object { $_ -match '\b(up|build|run|create)\b' }).Count -eq 0)
    & $entry -Command Stop
    Assert-Lifecycle (@($global:ITLifecycleCalls | Where-Object { $_ -like 'compose* stop' }).Count -eq 1)
    Write-Host "PASS: $script:checks lifecycle checks with Docker/HTTP mocks only."
} finally {
    Remove-Item Function:global:docker, Function:global:Invoke-RestMethod, Function:global:Invoke-WebRequest -ErrorAction SilentlyContinue
    Remove-Variable ITLifecycleCalls, ITLifecycleVolumes, ITLifecycleHttp, ITLifecycleCreateStatus, ITLifecycleNewProject -Scope Global -ErrorAction SilentlyContinue
    if (Test-Path $fixture) { Remove-Item $fixture -Recurse -Force }
}

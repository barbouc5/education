# Read-only by default. Opt-in preview check never creates a DRAFT/certification.
[CmdletBinding()]
param([switch]$CreateDeterministicPreview, [switch]$CreateAiPreview, [switch]$SelfTest,
    [ValidateSet('/eleves', '/cours')][string]$Route = '/eleves',
    [guid]$ProjectId = '00000000-0000-0000-0000-000000000001')
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function ConvertFrom-ITPreviewHttpResponse {
    param($Response)
    if ([int]$Response.StatusCode -ne 201) {
        throw "DETERMINISTIC_PREVIEW_HTTP_STATUS expected=201 received=$($Response.StatusCode)"
    }
    # JSON is UTF-8. Windows PowerShell 5.1 can decode .Content using a legacy
    # charset when application/json has no charset. Never repair the parsed text.
    $utf8 = [Text.UTF8Encoding]::new($false, $true)
    try { $json = $utf8.GetString($Response.RawContentStream.ToArray()) }
    catch { throw 'DETERMINISTIC_PREVIEW_RESPONSE_UTF8_INVALID' }
    return ($json | ConvertFrom-Json)
}

function Get-ITPreviewCodeUnits {
    param([string]$Value)
    return (($Value.ToCharArray() | ForEach-Object { 'U+{0:X4}' -f [int][char]$_ }) -join ' ')
}

function Assert-ITPreviewContract {
    param($Preview, [string]$Project, [string]$ExpectedRoute = '/eleves',
        [string]$ExpectedTitle = ('"\u00e9l\u00e8ves"' | ConvertFrom-Json))
    if ($Preview.projectId -cne $Project -or $Preview.generationMode -cne 'DETERMINISTIC' -or
        $Preview.validation.status -cne 'VALID' -or $Preview.assembly.status -cne 'ASSEMBLED' -or
        -not $Preview.previewId -or $Preview.assembly.plan.steps -isnot [array] -or
        $Preview.assembly.plan.steps.Count -ne 2) {
        throw 'DETERMINISTIC_PREVIEW_CONTRACT_INVALID'
    }
    Assert-ITRobotSteps $Preview.assembly.plan.steps $ExpectedRoute $ExpectedTitle
}

function Assert-ITRobotSteps {
    param($Steps, [string]$ExpectedRoute = '/eleves',
        [string]$ExpectedTitle = ('"\u00e9l\u00e8ves"' | ConvertFrom-Json))
    if ($Steps -isnot [array] -or $Steps.Count -ne 2) { throw 'PREVIEW_EXPECTED_EXACTLY_TWO_STEPS' }
    $keywords = @('Aller a la page EduPilot', 'Verifier le titre de page')
    $arguments = @($ExpectedRoute, $ExpectedTitle)
    for ($index = 0; $index -lt 2; $index++) {
        $stepNumber = $index + 1
        if ($steps[$index].keyword -isnot [string] -or $steps[$index].keyword -cne $keywords[$index]) {
            throw "DETERMINISTIC_PREVIEW_KEYWORD_MISMATCH step=$stepNumber expected=$($keywords[$index]) received=$($steps[$index].keyword)"
        }
        if ($steps[$index].arguments -isnot [array] -or $steps[$index].arguments.Count -ne 1 -or
            $steps[$index].arguments[0] -isnot [string]) {
            throw "DETERMINISTIC_PREVIEW_ARGUMENT_STRUCTURE_INVALID step=$stepNumber expected=one-string-array"
        }
        if ($steps[$index].arguments[0] -cne $arguments[$index]) {
            $expected = Get-ITPreviewCodeUnits $arguments[$index]
            $received = Get-ITPreviewCodeUnits $steps[$index].arguments[0]
            throw "DETERMINISTIC_PREVIEW_ARGUMENT_MISMATCH step=$stepNumber argument=0 expected=[$expected] received=[$received]"
        }
    }
}

function Assert-ITSecurityContextContract {
    param($Context, [string]$Project)
    $required = @('userId', 'authenticationMode', 'projectId', 'permissions', 'actions')
    if ($null -eq $Context -or @($required | Where-Object { $null -eq $Context.PSObject.Properties[$_] }).Count -gt 0) {
        throw 'SECURITY_CONTEXT_CONTRACT_INVALID: missing identity/authorization fields.'
    }
    $identity = [guid]::Empty
    if (-not [guid]::TryParse([string]$Context.userId, [ref]$identity) -or $identity -eq [guid]::Empty -or
        $Context.authenticationMode -cne 'LOCAL' -or $Context.projectId -cne $Project -or
        @($Context.permissions) -cnotcontains 'PROJECT_ACCESS' -or @($Context.actions) -cnotcontains 'PROJECT_READ') {
        throw 'SECURITY_CONTEXT_CONTRACT_INVALID: identity, mode or project access mismatch.'
    }
}

if ($SelfTest) {
    if ($CreateDeterministicPreview -or $CreateAiPreview) { throw 'SelfTest cannot be combined with a real preview request.' }
    $project = '00000000-0000-0000-0000-000000000001'
    $title = '"\u00e9l\u00e8ves"' | ConvertFrom-Json
    function New-FixtureResponse {
        $fixture = [ordered]@{
            projectId=$project; previewId='00000000-0000-0000-0000-000000000099'
            generationMode='DETERMINISTIC'; validation=@{status='VALID'}
            assembly=@{status='ASSEMBLED'; plan=@{steps=@(
                @{keyword='Aller a la page EduPilot'; arguments=@('/eleves')},
                @{keyword='Verifier le titre de page'; arguments=@($title)}
            )}}
        }
        $json = $fixture | ConvertTo-Json -Depth 12 -Compress
        $bytes = [Text.Encoding]::UTF8.GetBytes($json)
        return [pscustomobject]@{
            StatusCode=201; RawContentStream=[IO.MemoryStream]::new($bytes)
            # Reproduce a 5.1 legacy-decoded .Content while retaining correct HTTP bytes.
            Content=[Text.Encoding]::GetEncoding(28591).GetString($bytes)
        }
    }
    $script:checks = 0
    function Assert-RejectedFixture {
        param([scriptblock]$Operation, [string]$Code)
        $rejected = $false
        try { & $Operation }
        catch {
            if (-not $_.Exception.Message.StartsWith($Code)) { throw }
            $rejected = $true
        }
        if (-not $rejected) { throw "SelfTest expected rejection: $Code" }
        $script:checks++
    }
    $security = [pscustomobject]@{userId='00000000-0000-0000-0000-000000000002'; authenticationMode='LOCAL'; projectId=$project; permissions=@('PROJECT_ACCESS'); actions=@('PROJECT_READ')}
    Assert-ITSecurityContextContract $security $project
    $script:checks++
    foreach ($invalid in @($null, [pscustomobject]@{},
            [pscustomobject]@{userId=$security.userId; authenticationMode='SHARED'; projectId=$project; permissions=@('PROJECT_ACCESS'); actions=@('PROJECT_READ')},
            [pscustomobject]@{userId=$security.userId; authenticationMode='LOCAL'; projectId='other'; permissions=@('PROJECT_ACCESS'); actions=@('PROJECT_READ')},
            [pscustomobject]@{userId=$security.userId; authenticationMode='LOCAL'; projectId=$project; permissions=@(); actions=@('PROJECT_READ')})) {
        Assert-RejectedFixture { Assert-ITSecurityContextContract $invalid $project } 'SECURITY_CONTEXT_CONTRACT_INVALID'
    }
    $response = New-FixtureResponse
    try {
        $legacy = $response.Content | ConvertFrom-Json
        Assert-RejectedFixture { Assert-ITPreviewContract $legacy $project } 'DETERMINISTIC_PREVIEW_ARGUMENT_MISMATCH'
        $preview = ConvertFrom-ITPreviewHttpResponse $response
        Assert-ITPreviewContract $preview $project
        $script:checks++
        foreach ($status in @(200, 202, 400, 409, 500)) {
            $response.StatusCode = $status
            Assert-RejectedFixture { ConvertFrom-ITPreviewHttpResponse $response } 'DETERMINISTIC_PREVIEW_HTTP_STATUS'
        }
        $response.StatusCode = 201
        foreach ($wrongTitle in @('eleves', 'Eleves', 'ELEVES', '/cours', 'eleve', $title.ToUpperInvariant())) {
            $preview = ConvertFrom-ITPreviewHttpResponse $response
            $preview.assembly.plan.steps[1].arguments = @($wrongTitle)
            Assert-RejectedFixture { Assert-ITPreviewContract $preview $project } 'DETERMINISTIC_PREVIEW_ARGUMENT_MISMATCH'
        }
        $preview = ConvertFrom-ITPreviewHttpResponse $response
        $preview.assembly.plan.steps = @($preview.assembly.plan.steps[1], $preview.assembly.plan.steps[0])
        Assert-RejectedFixture { Assert-ITPreviewContract $preview $project } 'DETERMINISTIC_PREVIEW_KEYWORD_MISMATCH'
        $preview = ConvertFrom-ITPreviewHttpResponse $response
        $preview.assembly.plan.steps[0].arguments = @('/cours')
        Assert-RejectedFixture { Assert-ITPreviewContract $preview $project } 'DETERMINISTIC_PREVIEW_ARGUMENT_MISMATCH'
        $preview = ConvertFrom-ITPreviewHttpResponse $response
        $preview.assembly.plan.steps[1].arguments = @($title, 'extra')
        Assert-RejectedFixture { Assert-ITPreviewContract $preview $project } 'DETERMINISTIC_PREVIEW_ARGUMENT_STRUCTURE_INVALID'
        $preview = ConvertFrom-ITPreviewHttpResponse $response
        $preview.assembly.plan.steps[1].arguments = $title
        Assert-RejectedFixture { Assert-ITPreviewContract $preview $project } 'DETERMINISTIC_PREVIEW_ARGUMENT_STRUCTURE_INVALID'
        $preview = ConvertFrom-ITPreviewHttpResponse $response
        $preview.assembly.plan.steps += $preview.assembly.plan.steps[0]
        Assert-RejectedFixture { Assert-ITPreviewContract $preview $project } 'DETERMINISTIC_PREVIEW_CONTRACT_INVALID'
        Write-Host "PASS: $script:checks preview/security contract checks; no Docker, HTTP, database or DRAFT calls."
    } finally { $response.RawContentStream.Dispose() }
    return
}

$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    & docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Invalid Compose configuration.' }
    & docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml ps
    if ($LASTEXITCODE -ne 0) { throw 'Docker health listing failed.' }
    $lines = @(& docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml ps --all --format json)
    if ($LASTEXITCODE -ne 0) { throw 'Docker health metadata unavailable.' }
    $raw = ($lines -join "`n").Trim()
    if (-not $raw) { throw 'No IT containers found; nothing was started.' }
    if ($raw.StartsWith('[')) { $containers = @($raw | ConvertFrom-Json) }
    else { $containers = @($lines | Where-Object { $_.Trim() } | ForEach-Object { $_ | ConvertFrom-Json }) }
    foreach ($name in @('postgres', 'api', 'web', 'robot-runner', 'ai', 'test-web')) {
        $matches = @($containers | Where-Object { $_.Service -eq $name })
        if ($matches.Count -ne 1 -or $matches[0].State -ne 'running' -or $matches[0].Health -ne 'healthy') {
            throw "IT service $name is missing, stopped or unhealthy."
        }
    }
    $project = $ProjectId.ToString()
    # Exercise the actual Angular same-origin proxy, not only the exposed AI port.
    $scope = "http://127.0.0.1:14300/api/test-projects/$project"
    try {
        $identity = Invoke-RestMethod -Method Get -Uri "http://127.0.0.1:14300/api/security/me?projectId=$project" -TimeoutSec 30
        Assert-ITSecurityContextContract $identity $project
    } catch {
        throw 'SECURITY_CONTEXT_UNAVAILABLE: check matching AI/test-web images, proxy and configured project permissions. No credential was requested.'
    }
    Write-Host 'Server identity/project context verified through the Angular proxy; no technical token used.'
    foreach ($readinessRoute in @('design-eligibility', 'eligibility')) {
        try {
            $result = Invoke-RestMethod -Method Get -Uri "$scope/robot-catalog/$readinessRoute" -TimeoutSec 30
        } catch {
            # Print a controlled diagnostic, never headers, tokens or entire response objects.
            throw "Readiness check failed on $readinessRoute. Inspect its GET response; no bootstrap was attempted."
        }
        $result | Select-Object projectId, configurationVersion, eligible, status, message
        if (-not $result.eligible) { throw "Catalogue not admissible for $readinessRoute; do not recertify automatically." }
    }
    $target = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:14201/' -TimeoutSec 30
    if ($target.StatusCode -ne 200) { throw 'Target Web unavailable.' }
    $models = Invoke-RestMethod -Uri 'http://127.0.0.1:11434/api/tags' -TimeoutSec 10
    if (@($models.models | Where-Object { $_.name -eq 'gemma2:2b' }).Count -eq 0) {
        throw 'gemma2:2b missing from host Ollama. No model was downloaded.'
    }
    if ($CreateDeterministicPreview) {
        # ASCII JSON escapes keep this request correct under Windows PowerShell 5.1.
        # One POST only. No retries, DRAFT creation, Runner call or secret in the body.
        $body = '{"name":"IT - controle signature D6","businessDescription":"Verification de la configuration HMAC persistante","steps":[{"capability":"NAVIGATION","parameters":{"route":"/eleves"}},{"capability":"PAGE_TITLE_VERIFICATION","parameters":{"expectedTitle":"\u00e9l\u00e8ves"}}]}'
        $title = '"\u00e9l\u00e8ves"' | ConvertFrom-Json
        if ($Route -eq '/cours') { $body = $body.Replace('/eleves', '/cours').Replace('\u00e9l\u00e8ves', 'Cours'); $title = 'Cours' }
        $response = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$scope/deterministic-previews" `
            -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 30
        try { $preview = ConvertFrom-ITPreviewHttpResponse $response }
        finally { $response.RawContentStream.Dispose() }
        Assert-ITPreviewContract $preview $project $Route $title
        $preview | Select-Object previewId, projectId, generationMode, expiresAt
        Write-Host 'Deterministic preview created through the Angular proxy (HTTP 201). No DRAFT created.'
    }
    if ($CreateAiPreview) {
        # Explicit opt-in real model call: no retry, no DRAFT or Robot execution.
        $body = '{"businessRequest":"Ouvrir la page des \u00e9l\u00e8ves de l''application et v\u00e9rifier que le titre de la page est \u00e9l\u00e8ves"}'
        $title = '"\u00e9l\u00e8ves"' | ConvertFrom-Json
        if ($Route -eq '/cours') {
            $body = '{"businessRequest":"Ouvrir la page des cours et v\u00e9rifier que le titre de la page est Cours"}'
            $title = 'Cours'
        }
        $response = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$scope/test-specifications/previews" `
            -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 300
        try { $preview = ConvertFrom-ITPreviewHttpResponse $response }
        finally { $response.RawContentStream.Dispose() }
        if (-not $preview.previewId -or $preview.analysis.generationAllowed -ne $true -or
            $preview.robotPlanAssembly.status -cne 'ASSEMBLED') { throw 'AI_PREVIEW_NOT_ASSEMBLED' }
        # Both REST receipts carry the same RobotPlan contract; validate it without altering content.
        Assert-ITRobotSteps $preview.robotPlanAssembly.plan.steps $Route $title
        Write-Host "Real AI preview HTTP 201; exact two-step $Route plan validated. No DRAFT created."
    }
    Write-Host 'HTTP/catalogue/host-model checks passed. Docker-to-Ollama transport and browser flows still require the functional test.'
} finally { Pop-Location }

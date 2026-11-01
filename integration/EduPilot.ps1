# Windows PowerShell 5.1 entry point. Never calls down -v, replaces credentials or prints Compose secrets.
[CmdletBinding()]
param(
    [ValidateSet('Start', 'Update', 'Verify', 'Stop', 'RotateKey', 'KubernetesPlan')][string]$Command = 'Verify',
    [switch]$Functional,
    [switch]$MultiProject,
    [switch]$ConfirmRotation,
    [string]$Namespace = 'edupilot-integration',
    [string]$AiImage, [string]$ApiImage, [string]$WebImage, [string]$TestWebImage,
    [switch]$OpenShift,
    [string]$KustomizePath = 'kubectl'
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'EduPilot.Secrets.psm1') -Force -DisableNameChecking
$root = Split-Path -Parent $PSScriptRoot
if ($Command -eq 'KubernetesPlan') {
    if ($Namespace -notmatch '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$') { throw 'Invalid namespace.' }
    $images = @{'ai'=$AiImage; 'api'=$ApiImage; 'web'=$WebImage; 'test-web'=$TestWebImage}
    foreach ($value in $images.Values) {
        if ($value -notmatch '^[A-Za-z0-9._:/-]+@sha256:[0-9a-f]{64}$') { throw 'Four immutable application image references are required.' }
    }
    $temporary = Join-Path ([IO.Path]::GetTempPath()) ('edupilot-kustomize-' + [guid]::NewGuid().ToString('N'))
    try {
        [IO.Directory]::CreateDirectory($temporary) | Out-Null
        Copy-Item -Path (Join-Path $root 'deploy/kubernetes/*') -Destination $temporary -Recurse
        $resource = 'overlays/kubernetes'
        if ($OpenShift) { $resource = 'base' }
        $imageOverrides = @()
        foreach ($name in $images.Keys) {
            $parts = $images[$name].Split('@')
            $imageOverrides += @{name="registry.invalid/edupilot-$name"; newName=$parts[0]; digest=$parts[1]}
        }
        $configuration = @{apiVersion='kustomize.config.k8s.io/v1beta1'; kind='Kustomization';
            namespace=$Namespace; resources=@($resource); images=$imageOverrides}
        [IO.File]::WriteAllText((Join-Path $temporary 'kustomization.yaml'), ($configuration | ConvertTo-Json -Depth 10))
        $renderArguments = @('kustomize', $temporary)
        if ((Split-Path -Leaf $KustomizePath) -match '^kustomize(?:\.exe)?$') { $renderArguments = @('build', $temporary) }
        & $KustomizePath @renderArguments
        if ($LASTEXITCODE -ne 0) { throw 'Kustomize rendering failed. No cluster was contacted.' }
    } finally { if (Test-Path $temporary) { Remove-Item $temporary -Recurse -Force } }
    return
}
$environmentFile = Join-Path $PSScriptRoot '.env.integration'
$managed = Join-Path $root '.edupilot-secrets/managed/integration'
$hmacDefault = Join-Path $root '.edupilot-secrets/integration/dev-design-hmac'
$volumes = @('edupilot-it-postgres', 'edupilot-it-suites', 'edupilot-it-resources', 'edupilot-it-results')
$compose = @('compose', '-p', 'edupilot-it', '--env-file', $environmentFile, '-f', 'docker-compose.dev.yml')
function Invoke-ITDocker([string[]]$Arguments) {
    & docker @Arguments
    if ($LASTEXITCODE -ne 0) { throw 'Docker operation failed. No automatic cleanup, retry or rollback was attempted.' }
}
function Get-ITJson([string]$Uri) {
    try { return Invoke-RestMethod -Uri $Uri -TimeoutSec 15 }
    catch {
        if ($_.Exception.Response -and [int]$_.Exception.Response.StatusCode -eq 409 -and $_.ErrorDetails) {
            try {
                $body = $_.ErrorDetails.Message | ConvertFrom-Json
                if ($body.PSObject.Properties.Name -contains 'eligible' -and $body.PSObject.Properties.Name -contains 'status') { return $body }
            } catch { }
        }
        throw 'Functional HTTP preflight failed. Inspect server diagnostic codes; secrets were not printed.'
    }
}
if ($MultiProject -and (-not $Functional -or $Command -ne 'Verify')) { throw 'MULTIPROJECT_REQUIRES_VERIFY_FUNCTIONAL' }
Push-Location $root
$lock = $null
try {
    & docker info --format '{{.ServerVersion}}' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Docker Desktop unavailable. No secret initialized.' }
    # Lock separate from key files, so an empty first-install directory remains distinguishable.
    $lockDirectory = Join-Path $root '.edupilot-secrets/operations'
    Protect-ITDirectory $lockDirectory
    try { $lock = [IO.File]::Open((Join-Path $lockDirectory 'it.lock'), 'OpenOrCreate', 'ReadWrite', 'None') }
    catch { throw 'Another IT lifecycle operation is running. No concurrent initialization allowed.' }
    if ($Command -eq 'Stop') {
        if (-not (Test-Path $environmentFile)) { throw 'IT environment file missing; restore it before resolving Compose services.' }
        Invoke-ITDocker ($compose + @('stop')); return
    }
    # Reject shell overrides of secret paths/values; Compose gives them priority over --env-file.
    foreach ($name in @('IT_POSTGRES_PASSWORD','IT_ROBOT_RUNNER_TOKEN','IT_EDUPILOT_ADMIN_TOKEN',
            'IT_RUNNER_ED25519_PRIVATE_DER','IT_RUNNER_ED25519_PUBLIC_DER','IT_DESIGN_HMAC_DIRECTORY','IT_DESIGN_HMAC_KEY_ID')) {
        if (Test-Path "Env:$name") { throw "Process override $name is set. Clear it before using the managed entry point." }
    }
    $existingVolumes = @(& docker volume ls --format '{{.Name}}')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect storage; initialization refused.' }
    $containers = @(& docker ps -a --filter 'label=com.docker.compose.project=edupilot-it' --format '{{.ID}}')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect IT state.' }
    $hasState = (Test-Path (Join-Path $root '.edupilot-secrets/integration')) -or (Test-Path $managed) -or (Test-Path $hmacDefault) -or (Test-Path (Join-Path $PSScriptRoot '.state.json')) -or $containers.Count -gt 0
    $fresh = Assert-ITInstallationState (Test-Path $environmentFile) $hasState $existingVolumes
    if ($fresh) {
        if ($Command -ne 'Start') { throw 'First installation requires the Start command.' }
        Protect-ITDirectory $managed
        # First install only. Existing environments never enter this branch, even if a key is missing.
        & (Join-Path $PSScriptRoot 'Generate-Test-CertificationKeys.ps1') -OutputDirectory $managed
        & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmacDefault -Create
        $private = (Join-Path $managed 'runner-ed25519-private.der').Replace('\', '/')
        $public = (Join-Path $managed 'runner-ed25519-public.der').Replace('\', '/')
        $contents = "IT_POSTGRES_PASSWORD=$(New-ITSecret)`nIT_ROBOT_RUNNER_TOKEN=$(New-ITSecret)`nIT_EDUPILOT_ADMIN_TOKEN=$(New-ITSecret)`nIT_RUNNER_ED25519_PRIVATE_DER=$private`nIT_RUNNER_ED25519_PUBLIC_DER=$public`n"
        $temporaryEnv = Join-Path $managed '.env.pending'
        Write-ITNewSecretFile $temporaryEnv $contents
        [IO.File]::Move($temporaryEnv, $environmentFile)
        $contents = $null
        foreach ($volume in $volumes) { Invoke-ITDocker -Arguments @('volume', 'create', $volume) | Out-Null }
        Invoke-ITDocker -Arguments @('network', 'create', 'edupilot-it-network') | Out-Null
    }
    $values = Read-ITEnvironment $environmentFile
    foreach ($name in @('IT_POSTGRES_PASSWORD','IT_ROBOT_RUNNER_TOKEN','IT_EDUPILOT_ADMIN_TOKEN',
            'IT_RUNNER_ED25519_PRIVATE_DER','IT_RUNNER_ED25519_PUBLIC_DER')) {
        if (-not $values.ContainsKey($name) -or [string]::IsNullOrWhiteSpace($values[$name])) { throw "Missing $name; restore existing configuration." }
    }
    $hmac = $hmacDefault
    if ($values.ContainsKey('IT_DESIGN_HMAC_DIRECTORY')) {
        $hmac = $values['IT_DESIGN_HMAC_DIRECTORY']
        if (-not [IO.Path]::IsPathRooted($hmac)) { $hmac = Join-Path $root $hmac }
        $hmac = [IO.Path]::GetFullPath($hmac)
    }
    $keyId = 'it-design-hmac-v1'
    if ($values.ContainsKey('IT_DESIGN_HMAC_KEY_ID')) { $keyId = $values['IT_DESIGN_HMAC_KEY_ID'] }
    if (Test-Path (Join-Path $hmac '.rotation-in-progress')) { throw 'HMAC_ROTATION_INCOMPLETE: restore the protected backup as a set.' }
    & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmac -KeyId $keyId
    foreach ($name in @('IT_RUNNER_ED25519_PRIVATE_DER','IT_RUNNER_ED25519_PUBLIC_DER')) {
        $path = $values[$name]
        if ($path -match '(?i)(p37|ollama-lab)' -or -not (Test-Path -LiteralPath $path -PathType Leaf)) { throw 'Original IT certification key missing or invalid path. No replacement generated.' }
    }
    Invoke-ITDocker ($compose + @('config', '--quiet'))
    if ($Command -eq 'RotateKey') {
        if (-not $ConfirmRotation) { throw 'Rotation requires -ConfirmRotation; ordinary Start/Update never rotate.' }
        Invoke-ITDocker ($compose + @('stop', 'test-web', 'ai'))
        Rotate-ITHmac $hmac $keyId
        & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmac
    }
    if ($Command -in @('Start', 'Update', 'RotateKey')) {
        $robotImage = 'edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f'
        & docker image inspect $robotImage *> $null
        if ($LASTEXITCODE -ne 0) { throw 'Pinned Robot image unavailable. Restore/pull the verified image; do not replace its digest.' }
        & docker image inspect 'edu-pilot-robot-runner-service:it' *> $null
        if ($LASTEXITCODE -ne 0) { Invoke-ITDocker -Arguments @('build', '-t', 'edu-pilot-robot-runner-service:it', './EduPilot-robot-runner') }
        if ($Command -eq 'Update') {
            $current = Get-ITJson 'http://127.0.0.1:14300/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/eligibility'
            if (-not $current.eligible -and $current.status -ne 'CATALOG_CERTIFICATION_EXPIRED') {
                throw "V4_PREDEPLOYMENT_REVIEW_REQUIRED: $($current.status)"
            }
            # Validate the new packaged checksums against the running database before replacing services.
            Invoke-ITDocker ($compose + @('build', 'ai', 'api', 'web', 'test-web'))
            Invoke-ITDocker ($compose + @('run','--rm','--no-deps','ai',
                '--spring.main.web-application-type=none','--spring.profiles.active=integration',
                '--spring.flyway.enabled=false','--edupilot.tools.migration-command=validate',
                '--edupilot.robot.deterministic-preview.required=false',
                '--edupilot.security.local-mock.enabled=false',
                '--edupilot.security.local-mock.creator-project-grants.enabled=false',
                '--edupilot.security.local-operations='))
        }
        $arguments = @('up', '-d', '--wait', '--wait-timeout', '600')
        if ($Command -ne 'RotateKey') { $arguments += '--build' }
        Invoke-ITDocker ($compose + $arguments)
    }
    # Technical health is insufficient: wait for independently evaluated V4/design admission.
    $scope = 'http://127.0.0.1:14300/api/test-projects/00000000-0000-0000-0000-000000000001'
    $deadline = [DateTime]::UtcNow.AddSeconds(180)
    do {
        $eligibility = Get-ITJson "$scope/robot-catalog/eligibility"
        if ($eligibility.eligible) { break }
        if ($eligibility.status -notin @('CATALOG_CERTIFICATION_MISSING','CATALOG_CERTIFICATION_EXPIRED','CATALOG_VALIDATION_MISSING','CATALOG_ACTIVATION_MISSING')) {
            throw "V4_REVIEW_REQUIRED: $($eligibility.status). No configuration version or proof was rewritten."
        }
        if ($Command -eq 'Verify' -or [DateTime]::UtcNow -ge $deadline) { throw "V4_NOT_READY: $($eligibility.status)" }
        Write-Host "Waiting for physical V4 maintenance: $($eligibility.status)"
        Start-Sleep -Seconds 5
    } while ($true)
    & (Join-Path $PSScriptRoot 'Test-EduPilotDev.ps1') -CreateDeterministicPreview:$Functional -CreateAiPreview:$Functional
    if ($Functional) {
        & (Join-Path $PSScriptRoot 'Test-EduPilotDev.ps1') -CreateDeterministicPreview -CreateAiPreview -Route '/cours'
    }
    if ($MultiProject) {
        # Explicit opt-in creates only a dedicated project and previews. Never creates/deletes scenarios.
        $key = 'multiproject-' + [guid]::NewGuid().ToString('N')
        $body = @{technicalKey=$key; name='IT multiproject V4'; applicationType='ANGULAR_SPRING'; active=$true; testEngine='ROBOT_FRAMEWORK'} | ConvertTo-Json -Compress
        $response = Invoke-WebRequest -UseBasicParsing -Method Post -Uri 'http://127.0.0.1:14300/api/test-projects' `
            -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 300
        try {
            if ([int]$response.StatusCode -ne 201) { throw 'MULTIPROJECT_CREATE_EXPECTED_201' }
            $created = $response.Content | ConvertFrom-Json
        } finally { $response.RawContentStream.Dispose() }
        if (-not $created.id -or -not $created.robotConfigured) { throw 'MULTIPROJECT_ROBOT_NOT_INITIALIZED' }
        Write-Host "Dedicated multiproject test project: $($created.id) ($key)"
        $deadline = [DateTime]::UtcNow.AddSeconds(180)
        do {
            $readiness = Get-ITJson "http://127.0.0.1:14300/api/test-projects/$($created.id)/robot-catalog/eligibility"
            if ($readiness.projectId -ne $created.id) { throw 'MULTIPROJECT_ELIGIBILITY_PROJECT_MISMATCH' }
            if ($readiness.eligible -and $readiness.status -eq 'ELIGIBLE') { break }
            if ($readiness.status -notin @('CATALOG_PROFILE_INACTIVE','CATALOG_VALIDATION_MISSING','CATALOG_ACTIVATION_MISSING','CATALOG_CERTIFICATION_MISSING') -or [DateTime]::UtcNow -ge $deadline) {
                throw "MULTIPROJECT_V4_NOT_READY: $($readiness.status)"
            }
            Start-Sleep -Seconds 5
        } while ($true)
        foreach ($route in @('/eleves','/cours')) {
            & (Join-Path $PSScriptRoot 'Test-EduPilotDev.ps1') -ProjectId $created.id -CreateDeterministicPreview -CreateAiPreview -Route $route
        }
        Write-Host 'Independent project V4 admission and four real previews verified. Test project retained; no DRAFT created.'
    }
    # Reach Ollama from AI's network, not just the Windows host; only list model names.
    Invoke-ITDocker ($compose + @('exec','-T','ai','wget','-q','-O','/dev/null','http://host.docker.internal:11434/api/tags'))
    Write-Host 'IT technical/V4/design/host-model/AI-network checks passed. Real LLM fidelity and browser session require functional tests.'
} finally {
    if ($lock) { $lock.Dispose() }
    Pop-Location
}

[CmdletBinding()]
param(
    [switch]$ConfirmDeploy,
    [switch]$PostDeployVerify,
    [switch]$SelfTest,
    [int]$AiTimeoutSeconds = 180
)

# This script only targets the isolated Docker Desktop integration stack.
# PostDeployVerify is read-only: it never builds, migrates, restarts or restores.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $root 'docker-compose.integration.yml'
$environmentFile = Join-Path $PSScriptRoot '.env.integration'
$backupDirectory = Join-Path $PSScriptRoot 'backups'
$project = 'edupilot-it'
$projectId = '00000000-0000-0000-0000-000000000001'
$referenceExecutionId = 'd8aca9e0-e486-47aa-a7f1-1f2d09f9b0ec'
$containerNames = @(
    'edupilot-it-ai-1',
    'edupilot-it-postgres-1',
    'edupilot-it-robot-runner-1',
    'edupilot-it-api-1',
    'edupilot-it-test-web-1',
    'edupilot-it-web-1'
)
$results = New-Object 'System.Collections.Generic.List[object]'

function Add-Result {
    param([string]$Name, [bool]$Passed, [string]$Detail)
    $result = if ($Passed) { 'PASS' } else { 'FAIL' }
    $results.Add([pscustomobject]@{ Check = $Name; Result = $result; Detail = $Detail }) | Out-Null
    Write-Host "$result - $Name : $Detail"
    if (-not $Passed) { throw "Failed: $Name" }
}

function Test-NativeResult {
    param([int]$ExitCode, [object[]]$Output)
    # BuildKit may report progress on stderr; native exit code is authoritative.
    return $ExitCode -eq 0
}

function Invoke-Docker {
    param([string[]]$Arguments)
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = @(& docker @Arguments 2>&1)
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousPreference
    }
    foreach ($line in $output) { Write-Host $line }
    if (-not (Test-NativeResult -ExitCode $exitCode -Output $output)) {
        throw "Docker failed with exit code ${exitCode}: docker $($Arguments -join ' ')"
    }
    return $output
}

function Invoke-Compose {
    param([string[]]$Arguments)
    Invoke-Docker -Arguments (@('compose', '-p', $project, '--env-file', $environmentFile, '-f', $composeFile) + $Arguments) | Out-Null
}

function Get-DockerLabels {
    param([string]$ContainerName)
    $json = (Invoke-Docker -Arguments @('inspect', '--format', '{{json .Config.Labels}}', $ContainerName)) -join ''
    if ([string]::IsNullOrWhiteSpace($json) -or $json -eq 'null') {
        throw "No Docker labels returned for $ContainerName."
    }
    return ($json | ConvertFrom-Json)
}

function Get-OptionalJsonProperty {
    param([object]$Object, [string]$Name)
    if ($null -eq $Object) { return $null }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return [string]$property.Value
}

function Assert-ComposeIdentity {
    param([string]$ContainerName)
    $labels = Get-DockerLabels -ContainerName $ContainerName
    $composeProject = Get-OptionalJsonProperty -Object $labels -Name 'com.docker.compose.project'
    Add-Result -Name "Identity $ContainerName" -Passed ($composeProject -eq $project) -Detail 'Compose project label edupilot-it required'
}

function Invoke-Sql {
    param([string]$Query)
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = @($Query | & docker exec -i 'edupilot-it-postgres-1' psql -X -v ON_ERROR_STOP=1 -U edupilot_it -d edupilot_it -Atq 2>&1)
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousPreference
    }
    if ($exitCode -ne 0) { throw "SQL failed: $($output -join ' ')" }
    return ($output -join "`n").Trim()
}

function Get-Snapshot {
    return [pscustomobject]@{
        Flyway = Invoke-Sql "select string_agg(version, ',' order by installed_rank) from edupilot_test.flyway_schema_history where success and version is not null;"
        Counts = Invoke-Sql "select concat_ws('|', (select count(*) from edupilot_test.test_robot_scenario), (select count(*) from edupilot_test.test_robot_scenario_version), (select count(*) from edupilot_test.test_robot_execution), (select count(*) from edupilot_test.test_robot_execution_report));"
        ExecutionIds = Invoke-Sql "select coalesce(string_agg(id::text, ',' order by id), '') from edupilot_test.test_robot_execution;"
        ReportMetadata = Invoke-Sql "select coalesce(string_agg(id::text || ':' || report_type::text || ':' || file_reference || ':' || sha256 || ':' || byte_size::text, ',' order by id), '') from edupilot_test.test_robot_execution_report;"
    }
}

function Get-HttpStatus {
    param([string]$Method, [string]$Url, [string[]]$Headers, [string]$Body)
    $arguments = @('-s', '-o', 'NUL', '-w', '%{http_code}', '-X', $Method)
    foreach ($header in $Headers) { $arguments += @('-H', $header) }
    if ($null -ne $Body) { $arguments += @('-d', $Body) }
    $arguments += $Url
    $status = (& curl.exe @arguments)
    if ($LASTEXITCODE -ne 0) { throw "curl.exe failed with exit code $LASTEXITCODE for $Method $Url" }
    return ([string]$status).Trim()
}

function Test-ExpectedHttpStatus {
    param([string]$Actual, [string]$Expected)
    return $Actual -eq $Expected
}

function Test-AiAvailability {
    # TestProjectController exposes this documented, non-mutating GET endpoint.
    # An arbitrary HTTP response is deliberately not accepted.
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $status = & curl.exe -s -o NUL -w '%{http_code}' "http://localhost:18082/api/test-projects/$projectId"
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousPreference
    }
    return ($exitCode -eq 0) -and (Test-ExpectedHttpStatus -Actual ([string]$status).Trim() -Expected '200')
}

function Get-ReportManifest {
    param([string]$Path)
    $output = Invoke-Docker -Arguments @(
        'exec', 'edupilot-it-robot-runner-1', 'sh', '-c',
        'find /robot/results -type f \( -name report.html -o -name log.html -o -name output.xml \) -exec sha256sum {} \; | LC_ALL=C sort'
    )
    $output | Set-Content -LiteralPath $Path -Encoding UTF8
}

function Get-BaselineManifest {
    $expected = Join-Path $backupDirectory 'edupilot-it-reports-20261018-152218.sha256'
    if (Test-Path -LiteralPath $expected) { return Get-Item -LiteralPath $expected }
    return $null
}

function Test-ManifestEqual {
    param([string]$LeftPath, [string]$RightPath)
    $equal = Test-ManifestLinesEqual -Left @(Get-Content -LiteralPath $LeftPath) -Right @(Get-Content -LiteralPath $RightPath)
    return $equal
}

function Test-ManifestLinesEqual {
    param([object[]]$Left, [object[]]$Right)
    $left = @($Left | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Sort-Object)
    $right = @($Right | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Sort-Object)
    if ($left.Count -ne $right.Count) { return $false }
    for ($index = 0; $index -lt $left.Count; $index++) {
        if ($left[$index] -cne $right[$index]) { return $false }
    }
    return $true
}

function Assert-V8Schema {
    $snapshot = Get-Snapshot
    Add-Result -Name 'Flyway V1-V8 once' -Passed ($snapshot.Flyway -eq '1,2,3,4,5,6,7,8') -Detail $snapshot.Flyway
    Add-Result -Name 'Flyway V8 successful once' -Passed ((Invoke-Sql "select count(*) from edupilot_test.flyway_schema_history where version = '8' and success;") -eq '1') -Detail 'one successful V8 row required'
    Add-Result -Name 'Replay column is nullable UUID' -Passed ((Invoke-Sql "select count(*) from information_schema.columns where table_schema = 'edupilot_test' and table_name = 'test_robot_execution' and column_name = 'replayed_from_execution_id' and data_type = 'uuid' and is_nullable = 'YES';") -eq '1') -Detail 'replayed_from_execution_id'
    Add-Result -Name 'Replay composite FK is RESTRICT' -Passed ((Invoke-Sql "select count(*) from pg_constraint where conname = 'test_robot_execution_replayed_from_project_fk' and contype = 'f' and confdeltype = 'r' and pg_get_constraintdef(oid) like '%FOREIGN KEY (replayed_from_execution_id, project_id)%';") -eq '1') -Detail 'same-project FK / ON DELETE RESTRICT'
    Add-Result -Name 'Replay self-reference CHECK' -Passed ((Invoke-Sql "select count(*) from pg_constraint where conname = 'test_robot_execution_replayed_from_not_self' and contype = 'c' and pg_get_constraintdef(oid) like '%replayed_from_execution_id%<>%id%';") -eq '1') -Detail 'self-reference forbidden'
    Add-Result -Name 'Replay partial index' -Passed ((Invoke-Sql "select count(*) from pg_indexes where schemaname = 'edupilot_test' and indexname = 'test_robot_execution_replayed_from_idx' and indexdef like '%WHERE (replayed_from_execution_id IS NOT NULL)%';") -eq '1') -Detail 'partial replay-origin index'
    return $snapshot
}

function Get-ExpectedFlywayHistory {
    param([bool]$AllowV8)
    if ($AllowV8) { return '1,2,3,4,5,6,7,8' }
    return '1,2,3,4,5,6,7'
}

function Invoke-Preconditions {
    param([switch]$AllowV8)
    Add-Result -Name 'Docker context' -Passed (((Invoke-Docker -Arguments @('context', 'show')) -join '').Trim() -eq 'desktop-linux') -Detail 'desktop-linux required'
    Add-Result -Name 'Compose files' -Passed ((Test-Path -LiteralPath $composeFile) -and (Test-Path -LiteralPath $environmentFile)) -Detail 'files present'
    foreach ($containerName in $containerNames) { Assert-ComposeIdentity -ContainerName $containerName }
    Add-Result -Name 'PostgreSQL healthy' -Passed (((Invoke-Docker -Arguments @('inspect', '--format', '{{.State.Health.Status}}', 'edupilot-it-postgres-1')) -join '').Trim() -eq 'healthy') -Detail 'healthy'
    Add-Result -Name 'AI running' -Passed (((Invoke-Docker -Arguments @('inspect', '--format', '{{.State.Running}}', 'edupilot-it-ai-1')) -join '').Trim() -eq 'true') -Detail 'running'
    $snapshot = Get-Snapshot
    $expectedHistory = Get-ExpectedFlywayHistory -AllowV8 $AllowV8
    Add-Result -Name 'Expected Flyway history' -Passed ($snapshot.Flyway -eq $expectedHistory) -Detail $snapshot.Flyway
    return $snapshot
}

function Show-Results { $results | Format-Table -AutoSize }

if ($SelfTest) {
    Add-Result -Name 'HTTP availability accepts 200' -Passed (Test-ExpectedHttpStatus -Actual '200' -Expected '200') -Detail 'exact success status'
    Add-Result -Name 'HTTP availability rejects 404' -Passed (-not (Test-ExpectedHttpStatus -Actual '404' -Expected '200')) -Detail 'Actuator absence is not accepted'
    Add-Result -Name 'Docker stderr with zero is accepted' -Passed (Test-NativeResult -ExitCode 0 -Output @('BuildKit progress')) -Detail 'LASTEXITCODE only'
    Add-Result -Name 'Docker nonzero is rejected' -Passed (-not (Test-NativeResult -ExitCode 1 -Output @('error'))) -Detail 'LASTEXITCODE decides'
    $labelsWithoutCompose = [pscustomobject]@{ 'com.edupilot.validation' = 'flyway-v8' }
    Add-Result -Name 'Missing JSON property is safe' -Passed ($null -eq (Get-OptionalJsonProperty -Object $labelsWithoutCompose -Name 'com.docker.compose.project')) -Detail 'PS 5.1 / StrictMode safe'
    Add-Result -Name 'Manifest comparison ignores line order' -Passed (Test-ManifestLinesEqual -Left @('a  /one', 'b  /two') -Right @('b  /two', 'a  /one')) -Detail 'comparison normalizes line order before matching hashes'
    Add-Result -Name 'Post-deployment expects V1-V8' -Passed ((Get-ExpectedFlywayHistory -AllowV8 $true) -eq '1,2,3,4,5,6,7,8') -Detail 'PostDeployVerify cannot accept V1-V7'
    Show-Results
    exit 0
}

if ($ConfirmDeploy -and $PostDeployVerify) { throw 'Choose either ConfirmDeploy or PostDeployVerify.' }

if ($PostDeployVerify) {
    try {
        $null = Invoke-Preconditions -AllowV8
        Add-Result -Name 'AI project endpoint available' -Passed (Test-AiAvailability) -Detail 'GET /api/test-projects/{projectId} returns 200'
        $current = Assert-V8Schema
        $backup = Join-Path $backupDirectory 'edupilot-it-before-v8-deployment-20261018-152218.dump'
        Add-Result -Name 'Recorded pre-deployment backup exists' -Passed ((Test-Path -LiteralPath $backup) -and ((Get-Item -LiteralPath $backup).Length -gt 0)) -Detail $backup
        $baselineManifest = Get-BaselineManifest
        Add-Result -Name 'Recorded pre-deployment report manifest exists' -Passed ($null -ne $baselineManifest) -Detail 'edupilot-it-reports-20261018-152218.sha256'
        if ($null -ne $baselineManifest) {
            $temporaryManifest = Join-Path $env:TEMP 'edupilot-v8-postdeploy-reports.sha256'
            try {
                Get-ReportManifest -Path $temporaryManifest
                Add-Result -Name 'Physical report hashes unchanged' -Passed (Test-ManifestEqual -LeftPath $baselineManifest.FullName -RightPath $temporaryManifest) -Detail $baselineManifest.Name
            }
            finally {
                if (Test-Path -LiteralPath $temporaryManifest) { Remove-Item -LiteralPath $temporaryManifest -Force }
            }
        }
        Write-Warning 'No pre-deployment SQL or container-ID snapshot was persisted. This read-only mode records current values only; it cannot prove before/after SQL equality or unchanged IDs for the other five containers.'
        Write-Host "Current historical snapshot (not a pre-deployment baseline): counts=$($current.Counts); executionIds=$($current.ExecutionIds); reportMetadata=$($current.ReportMetadata)"
        $executionCountBefore = Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;"
        $replayStatus = Get-HttpStatus -Method 'POST' -Url "http://localhost:18082/api/test-projects/$projectId/robot-executions/$referenceExecutionId/replay" -Headers @('Content-Type: application/json') -Body '{"idempotencyKey":"unauthenticated-check"}'
        Add-Result -Name 'Replay denied without token' -Passed (Test-ExpectedHttpStatus -Actual $replayStatus -Expected '401') -Detail $replayStatus
        Add-Result -Name 'No execution created by denied Replay' -Passed ($executionCountBefore -eq (Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;")) -Detail $executionCountBefore
        Show-Results
        exit 0
    }
    catch {
        Write-Error $_
        Show-Results
        exit 1
    }
}

try {
    $before = Invoke-Preconditions
    if (-not $ConfirmDeploy) {
        Write-Host 'Verification complete; no mutation performed.'
        exit 0
    }
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    New-Item -ItemType Directory -Force -Path $backupDirectory | Out-Null
    $dump = Join-Path $backupDirectory "edupilot-it-before-v8-deployment-$stamp.dump"
    $manifest = Join-Path $backupDirectory "edupilot-it-reports-$stamp.sha256"
    $temporaryDump = '/tmp/edupilot-v8-backup.dump'
    Invoke-Docker -Arguments @('exec', 'edupilot-it-postgres-1', 'pg_dump', '-Fc', '-U', 'edupilot_it', '-d', 'edupilot_it', '-f', $temporaryDump) | Out-Null
    Invoke-Docker -Arguments @('cp', "edupilot-it-postgres-1`:$temporaryDump", $dump) | Out-Null
    Invoke-Docker -Arguments @('exec', 'edupilot-it-postgres-1', 'pg_restore', '-l', $temporaryDump) | Out-Null
    Invoke-Docker -Arguments @('exec', 'edupilot-it-postgres-1', 'rm', '-f', $temporaryDump) | Out-Null
    Add-Result -Name 'Backup nonempty' -Passed ((Get-Item -LiteralPath $dump).Length -gt 0) -Detail $dump
    Get-ReportManifest -Path $manifest
    Invoke-Compose -Arguments @('build', 'ai')
    Invoke-Compose -Arguments @('up', '-d', '--no-deps', 'ai')
    $deadline = (Get-Date).AddSeconds($AiTimeoutSeconds)
    do {
        Start-Sleep -Seconds 2
        $available = Test-AiAvailability
    } until ($available -or ((Get-Date) -gt $deadline))
    Add-Result -Name 'AI project endpoint available' -Passed $available -Detail 'GET /api/test-projects/{projectId} returns 200'
    $after = Assert-V8Schema
    Add-Result -Name 'Historical SQL snapshot unchanged' -Passed (($before.Counts -eq $after.Counts) -and ($before.ExecutionIds -eq $after.ExecutionIds) -and ($before.ReportMetadata -eq $after.ReportMetadata)) -Detail 'counts, IDs and report metadata'
    Show-Results
    exit 0
}
catch {
    Write-Error $_
    Show-Results
    exit 1
}

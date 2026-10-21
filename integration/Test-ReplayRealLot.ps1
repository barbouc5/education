[CmdletBinding()]
param(
    [string]$ApiBaseUrl = 'http://127.0.0.1:18082',
    [string]$AdminToken = $env:IT_EDUPILOT_ADMIN_TOKEN,
    [int]$TimeoutSeconds = 360,
    [switch]$ConfirmRun,
    [switch]$VerifyExistingRun,
    [switch]$SelfTest
)

# The default mode is read-only.  ConfirmRun is the only mode that submits Replay
# requests or refreshes their statuses, and is restricted to edupilot-it.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$project = 'edupilot-it'
$projectId = '00000000-0000-0000-0000-000000000001'
$passedSourceId = 'd8aca9e0-e486-47aa-a7f1-1f2d09f9b0ec'
$failedSourceId = '63b7912d-390a-4798-8fa5-188200b53e7c'
$containerNames = @(
    'edupilot-it-ai-1', 'edupilot-it-postgres-1', 'edupilot-it-robot-runner-1',
    'edupilot-it-api-1', 'edupilot-it-test-web-1', 'edupilot-it-web-1'
)
$results = New-Object 'System.Collections.Generic.List[object]'
$newExecutions = New-Object 'System.Collections.Generic.List[object]'
$adminHeaders = $null

function Add-Result {
    param([string]$Name, [ValidateSet('PASS','FAIL','SKIPPED')] [string]$Result, [string]$Detail)
    $results.Add([pscustomobject]@{ Check = $Name; Result = $Result; Detail = $Detail }) | Out-Null
    Write-Host "$Result - $Name : $Detail"
    if ($Result -eq 'FAIL') { throw "Failed: $Name" }
}

function Test-NativeExitCode {
    param([int]$ExitCode)
    return $ExitCode -eq 0
}

function Invoke-Docker {
    param([string[]]$Arguments)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = @(& docker @Arguments 2>&1)
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    foreach ($line in $output) { Write-Host $line }
    if (-not (Test-NativeExitCode -ExitCode $exitCode)) {
        throw "Docker failed with exit code ${exitCode}: docker $($Arguments -join ' ')"
    }
    return $output
}

function Get-OptionalProperty {
    param([object]$Object, [string]$Name)
    if ($null -eq $Object) { return $null }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}

function Get-DockerLabel {
    param([string]$ContainerName, [string]$LabelName)
    $json = (Invoke-Docker -Arguments @('inspect', '--format', '{{json .Config.Labels}}', $ContainerName)) -join ''
    if ([string]::IsNullOrWhiteSpace($json) -or $json -eq 'null') {
        throw "No labels returned for $ContainerName."
    }
    $labels = $json | ConvertFrom-Json
    return Get-OptionalProperty -Object $labels -Name $LabelName
}

function Invoke-Sql {
    param([string]$Query)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = @($Query | & docker exec -i edupilot-it-postgres-1 psql -X -v ON_ERROR_STOP=1 -U edupilot_it -d edupilot_it -Atq 2>&1)
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    if ($exitCode -ne 0) { throw "SQL failed: $($output -join ' ')" }
    return ($output -join "`n").Trim()
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [object]$Body,
        [hashtable]$Headers,
        [int[]]$ExpectedStatus = @(200)
    )
    $request = @{
        Method = $Method
        Uri = "$ApiBaseUrl$Path"
        ErrorAction = 'Stop'
    }
    if ($null -ne $Headers) { $request.Headers = $Headers }
    if ($null -ne $Body) {
        $request.ContentType = 'application/json'
        $request.Body = $Body | ConvertTo-Json -Compress -Depth 8
    }
    try {
        $response = Invoke-WebRequest @request -UseBasicParsing
        $status = [int]$response.StatusCode
        if ($ExpectedStatus -notcontains $status) { throw "Unexpected HTTP $status for $Method $Path." }
        $content = if ([string]::IsNullOrWhiteSpace($response.Content)) { $null } else { $response.Content | ConvertFrom-Json }
        return [pscustomobject]@{ StatusCode = $status; Body = $content; ExpectedFailure = $false }
    }
    catch {
        $response = $_.Exception.Response
        $status = if ($null -ne $response) { [int]$response.StatusCode } else { 0 }
        if ($ExpectedStatus -contains $status) {
            return [pscustomobject]@{ StatusCode = $status; Body = $null; ExpectedFailure = $true }
        }
        throw "API $Method $Path failed with HTTP $status."
    }
}

function Get-Execution {
    param([string]$ExecutionId)
    return (Invoke-Api -Method 'GET' -Path "/api/test-projects/$projectId/robot-executions/$ExecutionId" -Body $null -Headers $null).Body
}

function Get-Reports {
    param([string]$ExecutionId)
    $response = (Invoke-Api -Method 'GET' -Path "/api/test-projects/$projectId/robot-executions/$ExecutionId/reports" -Body $null -Headers $null).Body
    if ($null -eq $response) { return @() }
    if ($response -is [System.Array]) { return @($response) }
    return @($response)
}

function Test-ReportDownloads {
    param([string]$ExecutionId)
    foreach ($fileName in @('report.html', 'log.html', 'output.xml')) {
        $response = Invoke-WebRequest -UseBasicParsing -Method GET -Uri "$ApiBaseUrl/api/test-projects/$projectId/robot-executions/$ExecutionId/reports/$fileName" -ErrorAction Stop
        if ($response.StatusCode -ne 200 -or [string]::IsNullOrWhiteSpace([string]$response.Content)) {
            return $false
        }
    }
    return $true
}

function Get-ReportMap {
    param([object[]]$Reports)
    $map = @{}
    foreach ($report in $Reports) {
        foreach ($field in @('id', 'reportType', 'fileReference', 'sha256', 'byteSize')) {
            if ($null -eq (Get-OptionalProperty -Object $report -Name $field)) {
                throw "Missing persisted report field $field."
            }
        }
        $type = [string]$report.reportType
        if ($map.ContainsKey($type)) { throw "Duplicate report type $type." }
        $map[$type] = "$($report.id)|$($report.fileReference)|$($report.sha256)|$($report.byteSize)"
    }
    return $map
}

function Test-MapEqual {
    param([hashtable]$Left, [hashtable]$Right)
    if ($Left.Count -ne $Right.Count) { return $false }
    foreach ($key in $Left.Keys) {
        if (-not $Right.ContainsKey($key) -or $Left[$key] -cne $Right[$key]) { return $false }
    }
    return $true
}

function Get-PhysicalReportManifest {
    return @(
        Invoke-Docker -Arguments @(
            'exec', 'edupilot-it-robot-runner-1', 'sh', '-c',
            'find /robot/results -type f \( -name report.html -o -name log.html -o -name output.xml \) -exec sha256sum {} \; | LC_ALL=C sort'
        )
    )
}

function Test-StringSetEqual {
    param([object[]]$Left, [object[]]$Right)
    $leftValues = @($Left | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Sort-Object)
    $rightValues = @($Right | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Sort-Object)
    if ($leftValues.Count -ne $rightValues.Count) { return $false }
    for ($index = 0; $index -lt $leftValues.Count; $index++) {
        if ($leftValues[$index] -cne $rightValues[$index]) { return $false }
    }
    return $true
}

function Test-StringSetPreserved {
    param([object[]]$Before, [object[]]$After)
    $afterSet = @{}
    foreach ($line in @($After | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })) {
        $afterSet[[string]$line] = $true
    }
    foreach ($line in @($Before | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })) {
        if (-not $afterSet.ContainsKey([string]$line)) { return $false }
    }
    return $true
}

function Test-ExpectedReportMetadata {
    param([object[]]$Reports)
    $map = Get-ReportMap -Reports $Reports
    $expected = @('REPORT_HTML', 'LOG_HTML', 'OUTPUT_XML')
    if ($map.Count -ne $expected.Count) { return $false }
    foreach ($type in $expected) {
        if (-not $map.ContainsKey($type)) { return $false }
    }
    return $true
}

function Test-ReportFilesMatchMetadata {
    param([object]$Execution, [object[]]$Reports, [object[]]$Manifest)
    foreach ($report in $Reports) {
        $fileName = switch ([string]$report.reportType) {
            'REPORT_HTML' { 'report.html'; break }
            'LOG_HTML' { 'log.html'; break }
            'OUTPUT_XML' { 'output.xml'; break }
            default { return $false }
        }
        $expectedPath = "/robot/results/$($Execution.runnerExecutionId)/$fileName"
        $expectedLine = "$($report.sha256)  $expectedPath"
        if ($Manifest -notcontains $expectedLine) { return $false }
    }
    return $true
}

function Get-Snapshot {
    return [pscustomobject]@{
        Counts = Invoke-Sql "select concat_ws('|',(select count(*) from edupilot_test.test_robot_scenario),(select count(*) from edupilot_test.test_robot_scenario_version),(select count(*) from edupilot_test.test_robot_execution),(select count(*) from edupilot_test.test_robot_execution_report),(select count(*) from edupilot_test.test_robot_execution where replayed_from_execution_id is not null));"
        HistoricalExecutions = Invoke-Sql "select coalesce(string_agg(id::text || ':' || status::text || ':' || coalesce(replayed_from_execution_id::text,''), ',' order by id), '') from edupilot_test.test_robot_execution where id in ('$passedSourceId'::uuid, '$failedSourceId'::uuid);"
        HistoricalVersions = Invoke-Sql "select coalesce(string_agg(id::text || ':' || publication_status::text, ',' order by id), '') from edupilot_test.test_robot_scenario_version where id in (select scenario_version_id from edupilot_test.test_robot_execution where id in ('$passedSourceId'::uuid, '$failedSourceId'::uuid));"
        HistoricalReports = Invoke-Sql "select coalesce(string_agg(id::text || ':' || report_type::text || ':' || file_reference || ':' || sha256 || ':' || byte_size::text, ',' order by id), '') from edupilot_test.test_robot_execution_report where execution_id in ('$passedSourceId'::uuid, '$failedSourceId'::uuid);"
    }
}

function Test-ReplayCampaignCounts {
    param([string]$Before, [string]$After)
    $left = $Before -split '\|'
    $right = $After -split '\|'
    if ($left.Count -ne 5 -or $right.Count -ne 5) { return $false }
    return ([int64]$left[0] -eq [int64]$right[0]) -and
        ([int64]$left[1] -eq [int64]$right[1]) -and
        ([int64]$right[2] -eq ([int64]$left[2] + 3)) -and
        ([int64]$right[3] -ge ([int64]$left[3] + 9)) -and
        ([int64]$right[4] -eq ([int64]$left[4] + 3))
}

function Wait-TerminalExecution {
    param([string]$ExecutionId)
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        Start-Sleep -Seconds 2
        $execution = (Invoke-Api -Method 'POST' -Path "/api/test-projects/$projectId/robot-executions/$ExecutionId/refresh" -Body $null -Headers $adminHeaders -ExpectedStatus @(200)).Body
        if ($execution.status -in @('PASSED', 'FAILED', 'ERROR', 'TIMED_OUT', 'UNKNOWN')) { return $execution }
    } until ((Get-Date) -gt $deadline)
    throw "Replay execution $ExecutionId did not reach a terminal state within $TimeoutSeconds seconds."
}

function Assert-Preconditions {
    Add-Result -Name 'Docker context' -Result $(if (((Invoke-Docker -Arguments @('context', 'show')) -join '').Trim() -eq 'desktop-linux') { 'PASS' } else { 'FAIL' }) -Detail 'desktop-linux required'
    foreach ($containerName in $containerNames) {
        $label = Get-DockerLabel -ContainerName $containerName -LabelName 'com.docker.compose.project'
        Add-Result -Name "Compose identity $containerName" -Result $(if ($label -eq $project) { 'PASS' } else { 'FAIL' }) -Detail 'edupilot-it label required'
    }
    Add-Result -Name 'PostgreSQL healthy' -Result $(if (((Invoke-Docker -Arguments @('inspect', '--format', '{{.State.Health.Status}}', 'edupilot-it-postgres-1')) -join '').Trim() -eq 'healthy') { 'PASS' } else { 'FAIL' }) -Detail 'healthy'
    Add-Result -Name 'AI running' -Result $(if (((Invoke-Docker -Arguments @('inspect', '--format', '{{.State.Running}}', 'edupilot-it-ai-1')) -join '').Trim() -eq 'true') { 'PASS' } else { 'FAIL' }) -Detail 'running'
    Add-Result -Name 'Runner running' -Result $(if (((Invoke-Docker -Arguments @('inspect', '--format', '{{.State.Running}}', 'edupilot-it-robot-runner-1')) -join '').Trim() -eq 'true') { 'PASS' } else { 'FAIL' }) -Detail 'running'
    $ai = Invoke-Api -Method 'GET' -Path "/api/test-projects/$projectId" -Body $null -Headers $null
    Add-Result -Name 'AI project endpoint' -Result $(if ($ai.Body.id -eq $projectId) { 'PASS' } else { 'FAIL' }) -Detail 'GET project returns integration project'
    $flywayHistory = Invoke-Sql "select string_agg(version, ',' order by installed_rank) from edupilot_test.flyway_schema_history where success and version is not null;"
    Add-Result -Name 'Flyway V1-V8 history and unique V8' -Result $(if ($flywayHistory -eq '1,2,3,4,5,6,7,8' -and (Invoke-Sql "select count(*) from edupilot_test.flyway_schema_history where version='8' and success;") -eq '1') { 'PASS' } else { 'FAIL' }) -Detail $flywayHistory
    Add-Result -Name 'Runner suites and resources available' -Result $(if (((Invoke-Docker -Arguments @('exec', 'edupilot-it-robot-runner-1', 'sh', '-c', 'test -d /robot/e2e/tests && test -d /robot/e2e/resources && test -d /robot/results')) -join '').Length -eq 0) { 'PASS' } else { 'FAIL' }) -Detail 'Runner mounted directories'
    $passed = Get-Execution -ExecutionId $passedSourceId
    $failed = Get-Execution -ExecutionId $failedSourceId
    Add-Result -Name 'PASSED source execution' -Result $(if ($passed.status -eq 'PASSED') { 'PASS' } else { 'FAIL' }) -Detail $passedSourceId
    Add-Result -Name 'FAILED source execution' -Result $(if ($failed.status -eq 'FAILED') { 'PASS' } else { 'FAIL' }) -Detail $failedSourceId
    foreach ($execution in @($passed, $failed)) {
        $scenarioId = Invoke-Sql "select scenario_id::text from edupilot_test.test_robot_scenario_version where id='$($execution.scenarioVersionId)'::uuid and project_id='$projectId'::uuid;"
        if ([string]::IsNullOrWhiteSpace($scenarioId)) { throw "Scenario version $($execution.scenarioVersionId) is outside the integration project." }
        $version = (Invoke-Api -Method 'GET' -Path "/api/test-projects/$projectId/scenarios/$scenarioId/versions/$($execution.scenarioVersionId)" -Body $null -Headers $null).Body
        Add-Result -Name "Published source version $($execution.id)" -Result $(if ($version.publicationStatus -eq 'PUBLISHED') { 'PASS' } else { 'FAIL' }) -Detail $execution.scenarioVersionId
    }
    return [pscustomobject]@{ Passed = $passed; Failed = $failed }
}

function New-ReplayKey { return "replay-real-lot-$([guid]::NewGuid().ToString('N'))" }

function Invoke-Replay {
    param([string]$SourceExecutionId, [string]$IdempotencyKey, [int[]]$ExpectedStatus = @(200, 201))
    return Invoke-Api -Method 'POST' -Path "/api/test-projects/$projectId/robot-executions/$SourceExecutionId/replay" -Body @{ idempotencyKey = $IdempotencyKey } -Headers $adminHeaders -ExpectedStatus $ExpectedStatus
}

function Assert-ReplayLink {
    param([object]$Replay, [object]$Source)
    if ($Replay.id -eq $Source.id) { throw 'Replay ID must differ from source ID.' }
    if ($Replay.replayedFromExecutionId -ne $Source.id) { throw 'Replay origin link is incorrect.' }
    if ($Replay.scenarioVersionId -ne $Source.scenarioVersionId -or $Replay.environmentId -ne $Source.environmentId) {
        throw 'Replay did not preserve source version and environment.'
    }
}

function Add-SkippedForbiddenStates {
    foreach ($state in @('STARTING', 'QUEUED', 'RUNNING', 'UNKNOWN')) {
        $id = Invoke-Sql "select id::text from edupilot_test.test_robot_execution where project_id='$projectId'::uuid and status='$state' limit 1;"
        if ([string]::IsNullOrWhiteSpace($id)) {
            Add-Result -Name "Forbidden replay source $state" -Result 'SKIPPED' -Detail 'no persisted source in this state; covered by backend automated tests'
            continue
        }
        $before = Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;"
        $response = Invoke-Replay -SourceExecutionId $id -IdempotencyKey (New-ReplayKey) -ExpectedStatus @(409)
        Add-Result -Name "Forbidden replay source $state" -Result $(if ($response.ExpectedFailure -and $response.StatusCode -eq 409 -and $before -eq (Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;")) { 'PASS' } else { 'FAIL' }) -Detail 'HTTP 409 and no new execution'
    }
}

function Write-Report {
    param([System.Collections.IEnumerable]$NewExecutions, [string]$Path)

    # Do not pass a generic List through @(...), which PowerShell 5.1 can bind as
    # one collection object instead of a collection of report rows.  Materialise
    # both arrays explicitly before ConvertTo-Json.
    $resultRows = New-Object 'System.Collections.Generic.List[object]'
    foreach ($result in $results) {
        $resultRows.Add([pscustomobject]@{
            check = [string]$result.Check
            result = [string]$result.Result
            detail = [string]$result.Detail
        }) | Out-Null
    }
    $replayRows = New-Object 'System.Collections.Generic.List[object]'
    foreach ($execution in $NewExecutions) {
        $replayRows.Add([pscustomobject]@{
            id = [string]$execution.id
            replayedFromExecutionId = [string]$execution.replayedFromExecutionId
            scenarioVersionId = [string]$execution.scenarioVersionId
            environmentId = [string]$execution.environmentId
            runnerExecutionId = [string]$execution.runnerExecutionId
            status = [string]$execution.status
        }) | Out-Null
    }
    $report = [pscustomobject]@{
        campaign = 'Replay real Lot 2'
        timestampUtc = [DateTime]::UtcNow.ToString('o')
        target = $project
        results = $resultRows.ToArray()
        newReplays = $replayRows.ToArray()
    }
    $report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $Path -Encoding UTF8
    Write-Host "Report: $Path"
}

if ($SelfTest) {
    Add-Result -Name 'native zero accepted' -Result $(if (Test-NativeExitCode -ExitCode 0) { 'PASS' } else { 'FAIL' }) -Detail 'exit code governs native command success'
    Add-Result -Name 'native nonzero rejected' -Result $(if (-not (Test-NativeExitCode -ExitCode 1)) { 'PASS' } else { 'FAIL' }) -Detail 'exit code governs native command failure'
    $labels = [pscustomobject]@{ 'com.docker.compose.project' = 'edupilot-it' }
    Add-Result -Name 'safe JSON property lookup' -Result $(if ((Get-OptionalProperty -Object $labels -Name 'missing') -eq $null) { 'PASS' } else { 'FAIL' }) -Detail 'missing property is safe under StrictMode'
    Add-Result -Name 'report manifest comparison ignores ordering' -Result $(if (Test-StringSetEqual -Left @('a report', 'b log') -Right @('b log', 'a report')) { 'PASS' } else { 'FAIL' }) -Detail 'same hashes in another order'
    Add-Result -Name 'historical manifest permits new reports' -Result $(if (Test-StringSetPreserved -Before @('a report') -After @('b report', 'a report')) { 'PASS' } else { 'FAIL' }) -Detail 'all historical hashes remain present'
    Add-Result -Name 'historical report map comparison detects equality' -Result $(if (Test-MapEqual -Left @{ REPORT_HTML = 'one' } -Right @{ REPORT_HTML = 'one' }) { 'PASS' } else { 'FAIL' }) -Detail 'report metadata equality'
    Add-Result -Name 'historical report map comparison detects change' -Result $(if (-not (Test-MapEqual -Left @{ REPORT_HTML = 'one' } -Right @{ REPORT_HTML = 'two' })) { 'PASS' } else { 'FAIL' }) -Detail 'changed report metadata'
    Add-Result -Name 'campaign count model accepts three Replays' -Result $(if (Test-ReplayCampaignCounts -Before '1|2|4|6|0' -After '1|2|7|15|3') { 'PASS' } else { 'FAIL' }) -Detail 'sources/versions stable; replays and reports added'
    $temporaryReport = Join-Path $env:TEMP 'edupilot-replay-report-selftest.json'
    try {
        $sampleReplays = New-Object 'System.Collections.Generic.List[object]'
        $sampleReplays.Add([pscustomobject]@{ id='replay'; replayedFromExecutionId='source'; scenarioVersionId='version'; environmentId='environment'; runnerExecutionId='runner'; status='PASSED' }) | Out-Null
        Write-Report -NewExecutions $sampleReplays -Path $temporaryReport
        $written = Get-Content -LiteralPath $temporaryReport -Raw | ConvertFrom-Json
        Add-Result -Name 'final JSON report serializes generic lists' -Result $(if ($written.campaign -eq 'Replay real Lot 2' -and $written.results.Count -ge 1 -and $written.newReplays.id -eq 'replay') { 'PASS' } else { 'FAIL' }) -Detail 'result and replay rows are materialized arrays'
    }
    finally {
        if (Test-Path -LiteralPath $temporaryReport) { Remove-Item -LiteralPath $temporaryReport -Force }
    }
    $results | Format-Table -AutoSize
    exit 0
}

if ($ConfirmRun -and $VerifyExistingRun) {
    throw 'Choose either ConfirmRun or VerifyExistingRun.'
}

try {
    if ($ApiBaseUrl -notmatch '^http://(localhost|127\.0\.0\.1):18082/?$') { throw 'ApiBaseUrl must target only localhost:18082.' }
    $sources = Assert-Preconditions
    $snapshotBefore = Get-Snapshot
    $reportsBefore = @{
        Passed = Get-ReportMap -Reports (Get-Reports -ExecutionId $passedSourceId)
        Failed = Get-ReportMap -Reports (Get-Reports -ExecutionId $failedSourceId)
    }
    $filesBefore = Get-PhysicalReportManifest

    if (-not $ConfirmRun) {
        if ($VerifyExistingRun) {
            $knownReplays = @(
                [pscustomobject]@{ Id = '66baa0dd-ad85-4a34-98ec-e6406d119168'; Origin = $passedSourceId; ExpectedStatus = 'PASSED' },
                [pscustomobject]@{ Id = 'ad148e1b-7731-4245-96d2-782aa861feb2'; Origin = $failedSourceId; ExpectedStatus = 'FAILED' },
                [pscustomobject]@{ Id = 'c8629415-1d9e-4196-b780-5a9220ac85f7'; Origin = $passedSourceId; ExpectedStatus = 'PASSED' }
            )
            $currentSnapshot = Get-Snapshot
            Add-Result -Name 'Existing campaign counts' -Result $(if ($currentSnapshot.Counts -eq '1|2|7|15|3') { 'PASS' } else { 'FAIL' }) -Detail $currentSnapshot.Counts
            $manifest = Get-PhysicalReportManifest
            foreach ($known in $knownReplays) {
                $replay = Get-Execution -ExecutionId $known.Id
                $origin = if ($known.Origin -eq $passedSourceId) { $sources.Passed } else { $sources.Failed }
                Assert-ReplayLink -Replay $replay -Source $origin
                Add-Result -Name "Existing Replay link $($known.Id)" -Result 'PASS' -Detail "origin=$($known.Origin)"
                Add-Result -Name "Existing Replay status $($known.Id)" -Result $(if ($replay.status -eq $known.ExpectedStatus) { 'PASS' } else { 'FAIL' }) -Detail $replay.status
                $replayReports = Get-Reports -ExecutionId $known.Id
                Add-Result -Name "Existing Replay report metadata $($known.Id)" -Result $(if (Test-ExpectedReportMetadata -Reports $replayReports) { 'PASS' } else { 'FAIL' }) -Detail "count=$($replayReports.Count)"
                Add-Result -Name "Existing Replay report files $($known.Id)" -Result $(if (Test-ReportFilesMatchMetadata -Execution $replay -Reports $replayReports -Manifest $manifest) { 'PASS' } else { 'FAIL' }) -Detail 'SHA-256 and physical references'
                $newExecutions.Add($replay) | Out-Null
            }
            $expectedHistoricalExecutions = "${failedSourceId}:FAILED:,${passedSourceId}:PASSED:"
            Add-Result -Name 'Historical sources remain original' -Result $(if ($currentSnapshot.HistoricalExecutions -eq $expectedHistoricalExecutions) { 'PASS' } else { 'FAIL' }) -Detail $currentSnapshot.HistoricalExecutions
            Add-Result -Name 'Historical source report metadata' -Result $(if ((Test-ExpectedReportMetadata -Reports (Get-Reports -ExecutionId $passedSourceId)) -and (Test-ExpectedReportMetadata -Reports (Get-Reports -ExecutionId $failedSourceId))) { 'PASS' } else { 'FAIL' }) -Detail 'three metadata types on each historical source'
            Add-Result -Name 'Role-based authorization' -Result 'SKIPPED' -Detail 'no business RBAC exists; AdminMutationFilter provides token authentication only'
            Add-Result -Name 'Runner ambiguous-start injection' -Result 'SKIPPED' -Detail 'no isolated reversible fault injector; not run against shared services'
            Add-Result -Name 'Forbidden-state Replay rejection' -Result 'SKIPPED' -Detail 'VerifyExistingRun sends no mutating POST; covered by prior campaign/backend tests'
            $reportDirectory = Join-Path $PSScriptRoot 'reports'
            New-Item -ItemType Directory -Force -Path $reportDirectory | Out-Null
            Write-Report -NewExecutions $newExecutions -Path (Join-Path $reportDirectory ("replay-real-lot-verify-{0}.json" -f (Get-Date -Format 'yyyyMMdd-HHmmss')))
            $results | Format-Table -AutoSize
            exit 0
        }
        Write-Host 'Read-only prechecks passed. Planned campaign: V1 replay, same-key retry, V2 replay, V1 replay with a new key, unauthenticated/invalid-token checks, existing forbidden-state checks, then preservation checks.'
        $results | Format-Table -AutoSize
        exit 0
    }
    if ([string]::IsNullOrWhiteSpace($AdminToken)) { throw 'IT_EDUPILOT_ADMIN_TOKEN must be supplied without displaying it.' }
    $adminHeaders = @{ 'X-EduPilot-Admin-Token' = $AdminToken }

    $v1Key = New-ReplayKey
    $v1First = Invoke-Replay -SourceExecutionId $passedSourceId -IdempotencyKey $v1Key
    Add-Result -Name 'Replay PASSED source accepted' -Result 'PASS' -Detail $v1First.Body.id
    Assert-ReplayLink -Replay $v1First.Body -Source $sources.Passed
    $v1Final = Wait-TerminalExecution -ExecutionId $v1First.Body.id
    Add-Result -Name 'Replay PASSED source reaches terminal state' -Result $(if ($v1Final.status -eq 'PASSED') { 'PASS' } else { 'FAIL' }) -Detail $v1Final.status
    $newExecutions.Add($v1Final) | Out-Null

    $executionCount = Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;"
    $v1Repeat = Invoke-Replay -SourceExecutionId $passedSourceId -IdempotencyKey $v1Key
    Add-Result -Name 'Replay sequential idempotency' -Result $(if ($v1Repeat.Body.id -eq $v1First.Body.id -and $executionCount -eq (Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;")) { 'PASS' } else { 'FAIL' }) -Detail $v1First.Body.id

    $v2Key = New-ReplayKey
    $v2First = Invoke-Replay -SourceExecutionId $failedSourceId -IdempotencyKey $v2Key
    Add-Result -Name 'Replay FAILED source accepted' -Result 'PASS' -Detail $v2First.Body.id
    Assert-ReplayLink -Replay $v2First.Body -Source $sources.Failed
    $v2Final = Wait-TerminalExecution -ExecutionId $v2First.Body.id
    Add-Result -Name 'Replay FAILED source reaches terminal state' -Result $(if ($v2Final.status -eq 'FAILED') { 'PASS' } else { 'FAIL' }) -Detail $v2Final.status
    $newExecutions.Add($v2Final) | Out-Null

    $secondV1 = Invoke-Replay -SourceExecutionId $passedSourceId -IdempotencyKey (New-ReplayKey)
    Add-Result -Name 'New idempotency key creates distinct Replay' -Result $(if ($secondV1.Body.id -ne $v1First.Body.id) { 'PASS' } else { 'FAIL' }) -Detail $secondV1.Body.id
    Assert-ReplayLink -Replay $secondV1.Body -Source $sources.Passed
    $secondV1Final = Wait-TerminalExecution -ExecutionId $secondV1.Body.id
    Add-Result -Name 'Distinct PASSED Replay reaches terminal state' -Result $(if ($secondV1Final.status -eq 'PASSED') { 'PASS' } else { 'FAIL' }) -Detail $secondV1Final.status
    $newExecutions.Add($secondV1Final) | Out-Null

    $countBeforeUnauthenticated = Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;"
    $unauthenticated = Invoke-Api -Method 'POST' -Path "/api/test-projects/$projectId/robot-executions/$passedSourceId/replay" -Body @{ idempotencyKey = New-ReplayKey } -Headers $null -ExpectedStatus @(401)
    Add-Result -Name 'Replay without token is rejected' -Result $(if ($unauthenticated.ExpectedFailure -and $unauthenticated.StatusCode -eq 401 -and $countBeforeUnauthenticated -eq (Invoke-Sql "select count(*) from edupilot_test.test_robot_execution;")) { 'PASS' } else { 'FAIL' }) -Detail 'HTTP 401 / no execution'
    $invalid = Invoke-Api -Method 'POST' -Path "/api/test-projects/$projectId/robot-executions/$passedSourceId/replay" -Body @{ idempotencyKey = New-ReplayKey } -Headers @{ 'X-EduPilot-Admin-Token' = 'invalid-token' } -ExpectedStatus @(401)
    Add-Result -Name 'Replay with invalid token is rejected' -Result $(if ($invalid.ExpectedFailure -and $invalid.StatusCode -eq 401) { 'PASS' } else { 'FAIL' }) -Detail 'HTTP 401'
    Add-Result -Name 'Role-based authorization' -Result 'SKIPPED' -Detail 'no business RBAC exists; AdminMutationFilter currently provides token authentication only'

    Add-SkippedForbiddenStates
    Add-Result -Name 'Runner ambiguous-start injection' -Result 'SKIPPED' -Detail 'no pre-existing isolated reversible fault injector; not run against shared services'

    $snapshotAfter = Get-Snapshot
    Add-Result -Name 'Campaign persistence counts' -Result $(if (Test-ReplayCampaignCounts -Before $snapshotBefore.Counts -After $snapshotAfter.Counts) { 'PASS' } else { 'FAIL' }) -Detail "before=$($snapshotBefore.Counts); after=$($snapshotAfter.Counts)"
    Add-Result -Name 'Historical source executions unchanged' -Result $(if ($snapshotBefore.HistoricalExecutions -eq $snapshotAfter.HistoricalExecutions) { 'PASS' } else { 'FAIL' }) -Detail 'source IDs, statuses and replay origins'
    Add-Result -Name 'Published source versions unchanged' -Result $(if ($snapshotBefore.HistoricalVersions -eq $snapshotAfter.HistoricalVersions) { 'PASS' } else { 'FAIL' }) -Detail 'publication status'
    Add-Result -Name 'Historical report metadata unchanged' -Result $(if ($snapshotBefore.HistoricalReports -eq $snapshotAfter.HistoricalReports -and (Test-MapEqual -Left $reportsBefore.Passed -Right (Get-ReportMap -Reports (Get-Reports -ExecutionId $passedSourceId))) -and (Test-MapEqual -Left $reportsBefore.Failed -Right (Get-ReportMap -Reports (Get-Reports -ExecutionId $failedSourceId)))) { 'PASS' } else { 'FAIL' }) -Detail 'reference report metadata'
    Add-Result -Name 'Historical physical report hashes preserved' -Result $(if (Test-StringSetPreserved -Before $filesBefore -After (Get-PhysicalReportManifest)) { 'PASS' } else { 'FAIL' }) -Detail 'all pre-campaign report.html, log.html and output.xml remain intact'
    foreach ($execution in $newExecutions) {
        $reports = Get-Reports -ExecutionId $execution.id
        Add-Result -Name "Replay reports persisted $($execution.id)" -Result $(if ($reports.Count -ge 3) { 'PASS' } else { 'FAIL' }) -Detail "metadata count=$($reports.Count)"
        Add-Result -Name "Replay reports downloadable $($execution.id)" -Result $(if (Test-ReportDownloads -ExecutionId $execution.id) { 'PASS' } else { 'FAIL' }) -Detail 'report.html, log.html and output.xml'
    }
    foreach ($containerName in $containerNames) {
        Add-Result -Name "Service still running $containerName" -Result $(if (((Invoke-Docker -Arguments @('inspect', '--format', '{{.State.Running}}', $containerName)) -join '').Trim() -eq 'true') { 'PASS' } else { 'FAIL' }) -Detail 'running'
    }
    $reportDirectory = Join-Path $PSScriptRoot 'reports'
    New-Item -ItemType Directory -Force -Path $reportDirectory | Out-Null
    Write-Report -NewExecutions $newExecutions -Path (Join-Path $reportDirectory ("replay-real-lot-{0}.json" -f (Get-Date -Format 'yyyyMMdd-HHmmss')))
    $results | Format-Table -AutoSize
    exit 0
}
catch {
    Write-Error $_
    if ($ConfirmRun -or $VerifyExistingRun) {
        try {
            $reportDirectory = Join-Path $PSScriptRoot 'reports'
            New-Item -ItemType Directory -Force -Path $reportDirectory | Out-Null
            Write-Report -NewExecutions $newExecutions -Path (Join-Path $reportDirectory ("replay-real-lot-failed-{0}.json" -f (Get-Date -Format 'yyyyMMdd-HHmmss')))
        }
        catch { Write-Warning "Unable to persist failure report: $($_.Exception.Message)" }
    }
    $results | Format-Table -AutoSize
    exit 1
}

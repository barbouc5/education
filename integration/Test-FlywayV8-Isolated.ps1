[CmdletBinding()]
param(
    [string]$DumpPath = (Join-Path $PSScriptRoot 'backups/edupilot-it-before-v8.dump'),
    [string]$PostgresImage = 'postgres:15-alpine',
    [switch]$ConfirmRun,
    [switch]$KeepTemporaryResources,
    [switch]$SelfTest
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# This script deliberately has no Compose dependency: it restores the supplied custom
# dump into one uniquely-named PostgreSQL container and its own Docker volume only.
$RunId = [Guid]::NewGuid().ToString('N').Substring(0, 8)
$ContainerName = "edupilot-v8-validation-$RunId"
$VolumeName = "edupilot-v8-validation-data-$RunId"
$DatabaseName = 'edupilot_v8_validation'
$DatabaseUser = 'edupilot_v8_validator'
$DatabasePassword = "v8-" + [Guid]::NewGuid().ToString('N')
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$MigrationPath = Join-Path $ProjectRoot 'EduPilot-ai/src/main/resources/db/test-platform/V8__add_robot_execution_replay_origin.sql'
$CreatedContainer = $false
$CreatedVolume = $false
$Results = New-Object System.Collections.Generic.List[object]

function Add-Result {
    param([string]$Name, [bool]$Passed, [string]$Detail)
    $Results.Add([pscustomobject]@{
            Check = $Name
            Result = if ($Passed) { 'PASS' } else { 'FAIL' }
            Detail = $Detail
        }) | Out-Null
    $label = if ($Passed) { 'PASS' } else { 'FAIL' }
    Write-Host "$label - $Name : $Detail"
}

function Assert-Condition {
    param([bool]$Condition, [string]$Name, [string]$Detail)
    Add-Result -Name $Name -Passed $Condition -Detail $Detail
    if (-not $Condition) { throw "Validation failed: $Name" }
}

function Invoke-Docker {
    param([string[]]$DockerArguments, [switch]$AllowFailure)
    $output = @(& docker @DockerArguments 2>&1)
    if ($LASTEXITCODE -ne 0 -and -not $AllowFailure) {
        throw "Docker command failed ($($DockerArguments -join ' ')): $($output -join [Environment]::NewLine)"
    }
    return $output
}

function Invoke-ValidationSql {
    param([string]$Sql)
    # Piping SQL through stdin avoids platform-specific quoting and never writes it
    # to the host shell history. The password is held only in this process.
    $output = @($Sql | & docker exec -i $ContainerName psql -X -v ON_ERROR_STOP=1 -U $DatabaseUser -d $DatabaseName -Atq 2>&1)
    if ($LASTEXITCODE -ne 0) {
        throw "PostgreSQL command failed: $($output -join [Environment]::NewLine)"
    }
    return $output
}

function Get-Scalar {
    param([string]$Sql)
    $values = @(Invoke-ValidationSql -Sql $Sql | Where-Object { $_ -ne '' })
    if ($values.Count -ne 1) { throw "Expected one scalar result, received $($values.Count)." }
    return [string]$values[0]
}

function Get-HistoricalCounts {
    $row = Get-Scalar @'
SELECT concat_ws('|',
    (SELECT count(*) FROM edupilot_test.test_robot_scenario),
    (SELECT count(*) FROM edupilot_test.test_robot_scenario_version),
    (SELECT count(*) FROM edupilot_test.test_robot_execution),
    (SELECT count(*) FROM edupilot_test.test_robot_execution_report));
'@
    $parts = $row.Split('|')
    if ($parts.Count -ne 4) { throw "Unexpected historical-count result: $row" }
    return [pscustomobject]@{
        Scenarios = [Int64]$parts[0]
        Versions = [Int64]$parts[1]
        Executions = [Int64]$parts[2]
        Reports = [Int64]$parts[3]
    }
}

function Get-ReplayForeignKeyDefinitionSql {
    # pg_constraint.contype and confdeltype use PostgreSQL's internal "char"
    # type. Cast both operands before using the text concatenation operator.
    return "SELECT contype::text || '|' || confdeltype::text || '|' || pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = 'edupilot_test.test_robot_execution'::regclass AND conname = 'test_robot_execution_replayed_from_project_fk';"
}

function Assert-TemporaryNames {
    if ($ContainerName -notmatch '^edupilot-v8-validation-[0-9a-f]{8}$' -or
        $VolumeName -notmatch '^edupilot-v8-validation-data-[0-9a-f]{8}$' -or
        $DatabaseName -ne 'edupilot_v8_validation') {
        throw 'Temporary resource identity guard failed.'
    }
    if ($ContainerName -like 'edupilot-it*' -or $VolumeName -like 'edupilot-it*') {
        throw 'Refusing a name that could belong to edupilot-it.'
    }
}

function Get-OptionalJsonProperty {
    param([object]$Object, [string]$Name)
    if ($null -eq $Object) { return $null }
    # Access through the property collection is safe with Set-StrictMode when a
    # docker inspect JSON object has no such label at all.
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}

function Assert-ValidationResourceLabels {
    param([object]$Labels, [string]$ResourceName)
    if ($null -eq $Labels) {
        throw "Refusing unknown Docker resource '$ResourceName': labels are unavailable."
    }
    $validationLabel = Get-OptionalJsonProperty -Object $Labels -Name 'com.edupilot.validation'
    if ($validationLabel -ne 'flyway-v8') {
        throw "Refusing Docker resource '$ResourceName': validation ownership label is absent or invalid."
    }
    $composeProject = Get-OptionalJsonProperty -Object $Labels -Name 'com.docker.compose.project'
    if ($null -ne $composeProject) {
        throw "Refusing Docker resource '$ResourceName': it belongs to Docker Compose project '$composeProject'."
    }
}

function Get-DockerLabels {
    param([ValidateSet('container', 'volume')][string]$Kind, [string]$Name)
    $labelsText = if ($Kind -eq 'container') {
        (Invoke-Docker -DockerArguments @('inspect', '--format', '{{json .Config.Labels}}', $Name)) -join ''
    } else {
        (Invoke-Docker -DockerArguments @('volume', 'inspect', '--format', '{{json .Labels}}', $Name)) -join ''
    }
    if ([string]::IsNullOrWhiteSpace($labelsText) -or $labelsText -eq 'null') { return $null }
    return ($labelsText | ConvertFrom-Json)
}

function Assert-TemporaryIdentity {
    param([object]$Labels, [string]$ResourceName)
    Assert-TemporaryNames
    if ($PSBoundParameters.ContainsKey('Labels')) {
        Assert-ValidationResourceLabels -Labels $Labels -ResourceName $ResourceName
    }
}

function Remove-TemporaryResources {
    if ($KeepTemporaryResources) {
        Write-Warning "Temporary resources retained by explicit request: $ContainerName ; $VolumeName"
        return
    }
    try {
        Assert-TemporaryNames
        # A generated name is not enough: re-read the labels immediately before
        # deletion and refuse every Compose-managed or unlabelled resource.
        if ($CreatedContainer) {
            Assert-TemporaryIdentity -Labels (Get-DockerLabels -Kind container -Name $ContainerName) -ResourceName $ContainerName
        }
        if ($CreatedVolume) {
            Assert-TemporaryIdentity -Labels (Get-DockerLabels -Kind volume -Name $VolumeName) -ResourceName $VolumeName
        }
        if ($CreatedContainer) {
            Invoke-Docker -DockerArguments @('rm', '-f', $ContainerName) -AllowFailure | Out-Null
        }
        if ($CreatedVolume) {
            Invoke-Docker -DockerArguments @('volume', 'rm', $VolumeName) -AllowFailure | Out-Null
        }
    } catch {
        Write-Warning "Temporary resources were not removed because ownership verification failed: $($_.Exception.Message)"
    }
}

function Test-ExpectedFailure {
    param([scriptblock]$Action)
    try { & $Action; return $false } catch { return $true }
}

function Invoke-LabelSelfTest {
    $validWithoutCompose = [pscustomobject]@{ 'com.edupilot.validation' = 'flyway-v8' }
    $validWithCompose = [pscustomobject]@{
        'com.edupilot.validation' = 'flyway-v8'
        'com.docker.compose.project' = 'edupilot-it'
    }
    $missingOwner = [pscustomobject]@{}
    $checks = @(
        @{ Name = 'Compose label absent is accepted'; Passed = -not (Test-ExpectedFailure { Assert-ValidationResourceLabels -Labels $validWithoutCompose -ResourceName 'self-test' }) },
        @{ Name = 'Compose label present is rejected'; Passed = Test-ExpectedFailure { Assert-ValidationResourceLabels -Labels $validWithCompose -ResourceName 'self-test' } },
        @{ Name = 'Validation label absent is rejected'; Passed = Test-ExpectedFailure { Assert-ValidationResourceLabels -Labels $missingOwner -ResourceName 'self-test' } },
        @{ Name = 'Unknown resource is rejected'; Passed = Test-ExpectedFailure { Assert-ValidationResourceLabels -Labels $null -ResourceName 'self-test' } },
        @{ Name = 'FK SQL casts PostgreSQL internal char columns'; Passed = (Get-ReplayForeignKeyDefinitionSql) -match 'contype::text\s*\|\|.*confdeltype::text\s*\|\|' }
    )
    $failed = @($checks | Where-Object { -not $_.Passed })
    foreach ($check in $checks) {
        Write-Host "$(if ($check.Passed) { 'PASS' } else { 'FAIL' }) - $($check.Name)"
    }
    if ($failed.Count -ne 0) { throw 'Docker-label self-test failed.' }
}

if ($SelfTest) {
    Invoke-LabelSelfTest
    exit 0
}

if (-not $ConfirmRun) {
    Write-Host 'No action performed. Re-run with -ConfirmRun after reviewing the target and dump path.'
    exit 2
}

try {
    Assert-TemporaryNames
    Assert-Condition -Condition (Test-Path -LiteralPath $DumpPath -PathType Leaf) -Name 'backup exists' -Detail $DumpPath
    Assert-Condition -Condition (Test-Path -LiteralPath $MigrationPath -PathType Leaf) -Name 'V8 migration exists' -Detail $MigrationPath
    $dump = Get-Item -LiteralPath $DumpPath
    Assert-Condition -Condition ($dump.Length -gt 0) -Name 'backup is non-empty' -Detail ("{0} bytes" -f $dump.Length)
    try {
        $readProbe = [System.IO.File]::Open($dump.FullName, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::Read)
        $readProbe.Dispose()
        Add-Result -Name 'backup is readable' -Passed $true -Detail $dump.FullName
    } catch {
        Add-Result -Name 'backup is readable' -Passed $false -Detail $_.Exception.Message
        throw
    }

    Invoke-Docker -DockerArguments @('version', '--format', '{{.Server.Version}}') | Out-Null
    Add-Result -Name 'Docker daemon is reachable' -Passed $true -Detail 'Docker version query succeeded'

    # The generated names are unique and are checked again before cleanup.
    Invoke-Docker -DockerArguments @('volume', 'create', '--label', 'com.edupilot.validation=flyway-v8', $VolumeName) | Out-Null
    $CreatedVolume = $true
    Invoke-Docker -DockerArguments @(
        'run', '-d', '--name', $ContainerName,
        '--label', 'com.edupilot.validation=flyway-v8',
        '--network', 'none',
        '--mount', "type=volume,source=${VolumeName},target=/var/lib/postgresql/data",
        '-e', "POSTGRES_DB=$DatabaseName",
        '-e', "POSTGRES_USER=$DatabaseUser",
        '-e', "POSTGRES_PASSWORD=$DatabasePassword",
        $PostgresImage) | Out-Null
    $CreatedContainer = $true

    Assert-TemporaryIdentity -Labels (Get-DockerLabels -Kind container -Name $ContainerName) -ResourceName $ContainerName
    Add-Result -Name 'temporary container identity' -Passed $true -Detail $ContainerName
    Add-Result -Name 'container is not Compose-managed' -Passed $true -Detail 'No Compose project label'

    $ready = $false
    for ($attempt = 1; $attempt -le 30; $attempt++) {
        try {
            $probe = Invoke-ValidationSql -Sql 'SELECT 1;'
            if (($probe -join '') -match '1') { $ready = $true; break }
        } catch {
            Start-Sleep -Seconds 1
        }
    }
    Assert-Condition -Condition $ready -Name 'temporary PostgreSQL is ready' -Detail $ContainerName

    Invoke-Docker -DockerArguments @('cp', $dump.FullName, "${ContainerName}:/tmp/edupilot-it-before-v8.dump") | Out-Null
    Invoke-Docker -DockerArguments @('exec', $ContainerName, 'pg_restore', '--exit-on-error', '--no-owner', '--no-privileges',
            '-U', $DatabaseUser, '-d', $DatabaseName, '/tmp/edupilot-it-before-v8.dump') | Out-Null
    Add-Result -Name 'custom backup restored' -Passed $true -Detail 'Restored into temporary PostgreSQL only'

    $versionsBefore = Get-Scalar "SELECT string_agg(version, ',' ORDER BY installed_rank) FROM edupilot_test.flyway_schema_history WHERE success AND version IS NOT NULL;"
    Assert-Condition -Condition ($versionsBefore -eq '1,2,3,4,5,6,7') -Name 'Flyway V1 to V7 restored' -Detail $versionsBefore
    $v8Before = Get-Scalar "SELECT count(*) FROM edupilot_test.flyway_schema_history WHERE success AND version = '8';"
    Assert-Condition -Condition ($v8Before -eq '0') -Name 'Flyway V8 absent before validation' -Detail '0 rows'
    $countsBefore = Get-HistoricalCounts
    Add-Result -Name 'historical baseline captured' -Passed $true -Detail ("scenarios={0}, versions={1}, executions={2}, reports={3}" -f $countsBefore.Scenarios, $countsBefore.Versions, $countsBefore.Executions, $countsBefore.Reports)

    Invoke-Docker -DockerArguments @('cp', $MigrationPath, "${ContainerName}:/tmp/V8__add_robot_execution_replay_origin.sql") | Out-Null
    Invoke-Docker -DockerArguments @('exec', $ContainerName, 'psql', '-X', '-v', 'ON_ERROR_STOP=1', '-U', $DatabaseUser,
            '-d', $DatabaseName, '-f', '/tmp/V8__add_robot_execution_replay_origin.sql') | Out-Null
    Add-Result -Name 'V8 applied to temporary copy' -Passed $true -Detail 'No Flyway history row is added: this validates the SQL file directly'

    Assert-Condition -Condition ((Get-Scalar "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'edupilot_test' AND table_name = 'test_robot_execution' AND column_name = 'replayed_from_execution_id' AND is_nullable = 'YES';") -eq '1') -Name 'V8 replay origin column' -Detail 'nullable UUID column present'
    $constraints = Get-Scalar "SELECT string_agg(conname, ',' ORDER BY conname) FROM pg_constraint WHERE conrelid = 'edupilot_test.test_robot_execution'::regclass AND conname IN ('test_robot_execution_id_project_unique','test_robot_execution_replayed_from_project_fk','test_robot_execution_replayed_from_not_self');"
    Assert-Condition -Condition ($constraints -eq 'test_robot_execution_id_project_unique,test_robot_execution_replayed_from_not_self,test_robot_execution_replayed_from_project_fk') -Name 'V8 constraints present' -Detail $constraints
    $foreignKeyDefinition = Get-Scalar (Get-ReplayForeignKeyDefinitionSql)
    Assert-Condition -Condition ($foreignKeyDefinition -like 'f|r|*FOREIGN KEY (replayed_from_execution_id, project_id)*REFERENCES edupilot_test.test_robot_execution(id, project_id)*') -Name 'V8 same-project FK definition' -Detail $foreignKeyDefinition
    $checkDefinition = Get-Scalar "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = 'edupilot_test.test_robot_execution'::regclass AND conname = 'test_robot_execution_replayed_from_not_self';"
    Assert-Condition -Condition ($checkDefinition -match 'replayed_from_execution_id.*<>.*id') -Name 'V8 self-reference CHECK definition' -Detail $checkDefinition
    Assert-Condition -Condition ((Get-Scalar "SELECT count(*) FROM pg_indexes WHERE schemaname = 'edupilot_test' AND tablename = 'test_robot_execution' AND indexname = 'test_robot_execution_replayed_from_idx';") -eq '1') -Name 'V8 replay-origin index present' -Detail 'partial index found'

    # A PowerShell here-string terminator must be alone on its line. Keeping the
    # SQL in a variable also makes the psql call unambiguous under Windows PS 5.1.
    $negativeConstraintSql = @'
BEGIN;
DO $$
DECLARE
    project_a uuid := '90000000-0000-0000-0000-000000000001';
    project_b uuid := '90000000-0000-0000-0000-000000000002';
    environment_a uuid := '90000000-0000-0000-0000-000000000011';
    environment_b uuid := '90000000-0000-0000-0000-000000000012';
    scenario_a uuid := '90000000-0000-0000-0000-000000000021';
    scenario_b uuid := '90000000-0000-0000-0000-000000000022';
    version_a uuid := '90000000-0000-0000-0000-000000000031';
    version_b uuid := '90000000-0000-0000-0000-000000000032';
    origin_a uuid := '90000000-0000-0000-0000-000000000041';
    child_b uuid := '90000000-0000-0000-0000-000000000042';
    self_id uuid := '90000000-0000-0000-0000-000000000043';
BEGIN
    INSERT INTO edupilot_test.test_project (id, technical_key, name, application_type) VALUES
        (project_a, 'v8-validation-a', 'V8 validation A', 'TEST'),
        (project_b, 'v8-validation-b', 'V8 validation B', 'TEST');
    INSERT INTO edupilot_test.test_environment (id, project_id, code, name, browser_base_url, runner_base_url) VALUES
        (environment_a, project_a, 'V8A', 'V8 A', 'http://a.invalid', 'http://runner-a.invalid'),
        (environment_b, project_b, 'V8B', 'V8 B', 'http://b.invalid', 'http://runner-b.invalid');
    INSERT INTO edupilot_test.test_robot_scenario (id, project_id, business_name) VALUES
        (scenario_a, project_a, 'V8 A'), (scenario_b, project_b, 'V8 B');
    INSERT INTO edupilot_test.test_robot_scenario_version
        (id, scenario_id, project_id, version_number, business_description, robot_plan, robot_source, robot_source_sha256, catalog_configuration_version)
    VALUES
        (version_a, scenario_a, project_a, 1, 'V8 A', '{"steps":[]}'::jsonb, '*** Test Cases ***', repeat('a', 64), 1),
        (version_b, scenario_b, project_b, 1, 'V8 B', '{"steps":[]}'::jsonb, '*** Test Cases ***', repeat('b', 64), 1);
    INSERT INTO edupilot_test.test_robot_execution
        (id, scenario_version_id, project_id, environment_id, runner_execution_id, status, queued_at)
    VALUES (origin_a, version_a, project_a, environment_a, '90000000-0000-0000-0000-000000000051', 'QUEUED', CURRENT_TIMESTAMP);
    BEGIN
        INSERT INTO edupilot_test.test_robot_execution
            (id, scenario_version_id, project_id, environment_id, runner_execution_id, replayed_from_execution_id, status, queued_at)
        VALUES (child_b, version_b, project_b, environment_b, '90000000-0000-0000-0000-000000000052', origin_a, 'QUEUED', CURRENT_TIMESTAMP);
        RAISE EXCEPTION 'cross-project replay origin unexpectedly accepted';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO edupilot_test.test_robot_execution
            (id, scenario_version_id, project_id, environment_id, runner_execution_id, replayed_from_execution_id, status, queued_at)
        VALUES (self_id, version_a, project_a, environment_a, '90000000-0000-0000-0000-000000000053', self_id, 'QUEUED', CURRENT_TIMESTAMP);
        RAISE EXCEPTION 'self replay origin unexpectedly accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
ROLLBACK;
'@
    Invoke-ValidationSql -Sql $negativeConstraintSql | Out-Null
    Add-Result -Name 'cross-project and self-reference constraints reject invalid data' -Passed $true -Detail 'Validated inside a rolled-back transaction'

    $countsAfter = Get-HistoricalCounts
    $sameCounts = $countsBefore.Scenarios -eq $countsAfter.Scenarios -and
        $countsBefore.Versions -eq $countsAfter.Versions -and
        $countsBefore.Executions -eq $countsAfter.Executions -and
        $countsBefore.Reports -eq $countsAfter.Reports
    Assert-Condition -Condition $sameCounts -Name 'historical row counts unchanged' -Detail ("before={0}/{1}/{2}/{3}; after={4}/{5}/{6}/{7}" -f $countsBefore.Scenarios, $countsBefore.Versions, $countsBefore.Executions, $countsBefore.Reports, $countsAfter.Scenarios, $countsAfter.Versions, $countsAfter.Executions, $countsAfter.Reports)

    Write-Host ''
    Write-Host 'V8 isolated validation report'
    $Results | Format-Table -AutoSize
    $failedResults = @($Results | Where-Object { $_.Result -eq 'FAIL' })
    if ($failedResults.Count -gt 0) { exit 1 }
    exit 0
} catch {
    Add-Result -Name 'validation execution' -Passed $false -Detail $_.Exception.Message
    Write-Error $_
    exit 1
} finally {
    Remove-TemporaryResources
}

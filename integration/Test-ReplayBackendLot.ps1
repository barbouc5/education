[CmdletBinding()]
param(
    [ValidateSet('Auto', 'Wrapper', 'Docker', 'System')]
    [string]$MavenMode = 'Auto',
    [string]$MavenExecutable = 'mvn',
    [string]$MavenImage = 'maven:3.9.11-eclipse-temurin-21',
    [switch]$ConfirmRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$AiRoot = Join-Path $ProjectRoot 'EduPilot-ai'
$MavenCache = Join-Path $ProjectRoot '.m2-cache'
$MavenWrapper = Join-Path $AiRoot 'mvnw.cmd'
$UpgradeReport = Join-Path $AiRoot 'target/surefire-reports/TEST-com.scholarmba.ai.robot.scenario.persistence.FlywayV8UpgradePostgresIntegrationTest.xml'
$Results = New-Object System.Collections.Generic.List[object]
$ResolvedMavenMode = $null

function Add-Result {
    param([string]$Name, [bool]$Passed, [string]$Detail)
    $Results.Add([pscustomobject]@{ Check = $Name; Result = $(if ($Passed) { 'PASS' } else { 'FAIL' }); Detail = $Detail }) | Out-Null
    Write-Host "$(if ($Passed) { 'PASS' } else { 'FAIL' }) - $Name : $Detail"
    if (-not $Passed) { throw "Validation failed: $Name" }
}

function Invoke-Docker {
    param([string[]]$DockerArguments)
    & docker @DockerArguments
    if ($LASTEXITCODE -ne 0) { throw "Docker failed with exit code $LASTEXITCODE." }
}

function Test-MavenWrapperJava21 {
    if (-not (Test-Path -LiteralPath $MavenWrapper -PathType Leaf)) { return $false }
    $output = @(& $MavenWrapper '-v' 2>&1)
    if ($LASTEXITCODE -ne 0) { return $false }
    return (($output -join [Environment]::NewLine) -match 'Java version:\s*21([.,]|\s|$)')
}

function Resolve-MavenMode {
    if ($MavenMode -eq 'Wrapper' -or $MavenMode -eq 'Auto') {
        if (Test-MavenWrapperJava21) { return 'Wrapper' }
        if ($MavenMode -eq 'Wrapper') { throw 'mvnw.cmd is missing or is not running with Java 21.' }
    }
    if ($MavenMode -eq 'System') {
        $command = Get-Command $MavenExecutable -ErrorAction SilentlyContinue
        if ($null -eq $command) { throw "Maven executable '$MavenExecutable' is unavailable." }
        return 'System'
    }
    return 'Docker'
}

function Assert-DockerSocketForTestcontainers {
    Invoke-Docker -DockerArguments @('version', '--format', '{{.Server.Version}}') | Out-Null
    # The CLI probe validates both the Linux socket path inside a container and a
    # real Docker API request. The V7->V8 test below is the definitive check.
    Invoke-Docker -DockerArguments @(
        'run', '--rm',
        '-v', '/var/run/docker.sock:/var/run/docker.sock',
        'docker:27-cli', 'version', '--format', '{{.Server.Version}}') | Out-Null
    Add-Result -Name 'Docker socket is usable from Linux containers' -Passed $true -Detail '/var/run/docker.sock responds to Docker CLI'
}

function Invoke-Maven {
    param([string[]]$Arguments)
    if ($ResolvedMavenMode -eq 'Wrapper') {
        Push-Location $AiRoot
        try {
            & $MavenWrapper @Arguments
            if ($LASTEXITCODE -ne 0) { throw "Maven Wrapper failed with exit code $LASTEXITCODE." }
        } finally {
            Pop-Location
        }
        return
    }
    if ($ResolvedMavenMode -eq 'System') {
        Push-Location $AiRoot
        try {
            & $MavenExecutable @Arguments
            if ($LASTEXITCODE -ne 0) { throw "Maven failed with exit code $LASTEXITCODE." }
        } finally {
            Pop-Location
        }
        return
    }
    if (-not (Test-Path -LiteralPath $MavenCache -PathType Container)) {
        New-Item -ItemType Directory -Path $MavenCache | Out-Null
    }
    Invoke-Docker -DockerArguments (@(
            'run', '--rm',
            '-v', ("{0}:/workspace" -f $AiRoot),
            '-v', ("{0}:/root/.m2" -f $MavenCache),
            '-v', '/var/run/docker.sock:/var/run/docker.sock',
            '-w', '/workspace',
            $MavenImage, 'mvn') + $Arguments)
}

function Assert-FlywayUpgradeNotSkipped {
    if (-not (Test-Path -LiteralPath $UpgradeReport -PathType Leaf)) {
        throw "Flyway upgrade report not found: $UpgradeReport"
    }
    [xml]$report = Get-Content -LiteralPath $UpgradeReport -Raw
    $suite = $report.testsuite
    $skipped = [int]$suite.skipped
    $failures = [int]$suite.failures
    $errors = [int]$suite.errors
    Add-Result -Name 'Flyway V7 to V8 PostgreSQL test executed' -Passed ($skipped -eq 0 -and $failures -eq 0 -and $errors -eq 0) -Detail ("tests={0}, skipped={1}, failures={2}, errors={3}" -f $suite.tests, $skipped, $failures, $errors)
}

if (-not $ConfirmRun) {
    Write-Host 'No action performed. Re-run with -ConfirmRun to execute temporary PostgreSQL and Maven tests.'
    exit 2
}

try {
    Add-Result -Name 'EduPilot AI module exists' -Passed (Test-Path -LiteralPath $AiRoot -PathType Container) -Detail $AiRoot
    Add-Result -Name 'V8 migration exists' -Passed (Test-Path -LiteralPath (Join-Path $AiRoot 'src/main/resources/db/test-platform/V8__add_robot_execution_replay_origin.sql') -PathType Leaf) -Detail 'Replay migration found'
    $ResolvedMavenMode = Resolve-MavenMode
    Add-Result -Name 'Maven execution mode' -Passed $true -Detail $ResolvedMavenMode
    if ($ResolvedMavenMode -eq 'Docker') { Assert-DockerSocketForTestcontainers }

    Invoke-Maven -Arguments @('-q', '-Dtest=FlywayV8UpgradePostgresIntegrationTest', 'test')
    Assert-FlywayUpgradeNotSkipped

    Invoke-Maven -Arguments @('-q', 'test')
    Add-Result -Name 'Full EduPilot AI Maven suite' -Passed $true -Detail 'mvn test completed'

    Write-Host ''
    Write-Host 'Replay backend lot report'
    $Results | Format-Table -AutoSize
    exit 0
} catch {
    Write-Error $_
    exit 1
}

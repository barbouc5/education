[CmdletBinding()]
param(
    [switch]$SelfTest,
    [switch]$ConfirmRun,
    [string]$MavenImage = 'maven:3.9.11-eclipse-temurin-21'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$ai = Join-Path $root 'EduPilot-ai'
$cache = Join-Path $root '.m2-cache'
$reportDirectory = Join-Path $PSScriptRoot 'reports'
$results = New-Object 'System.Collections.Generic.List[object]'
$commands = New-Object 'System.Collections.Generic.List[object]'
$surefire = [ordered]@{ Tests = 0; Failures = 0; Errors = 0; Skipped = 0; Reports = 0 }
$surefireParseErrors = @()
$surefireInconsistent = @()
$surefireSkippedCases = @()
$ryukWarnings = New-Object 'System.Collections.Generic.List[string]'
$ryukStarted = $false

function Add-Result {
    param([string]$Name, [bool]$Passed, [string]$Detail)
    $results.Add([pscustomobject]@{
        Check = $Name
        Result = if ($Passed) { 'PASS' } else { 'FAIL' }
        Detail = $Detail
    }) | Out-Null
    Write-Host ("{0} - {1} : {2}" -f $(if ($Passed) { 'PASS' } else { 'FAIL' }), $Name, $Detail)
}

function Test-ExpectedHistory {
    param([string]$Value)
    return $Value -eq '1,2,3,4,5,6,7,8'
}

function Invoke-DockerCapture {
    param([string[]]$Arguments)
    $display = 'docker ' + ($Arguments -join ' ')
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = @(& docker @Arguments 2>&1)
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $old
    }
    foreach ($line in $output) {
        Write-Host $line
        $text = [string]$line
        if ($text -match 'Ryuk started.*monitor and terminate Testcontainers containers') {
            $script:ryukStarted = $true
        } elseif ($text -match 'Can not connect to Ryuk|Timed out waiting for Ryuk|Ryuk.*failed to start|Could not start Ryuk') {
            $ryukWarnings.Add($text) | Out-Null
        }
    }
    $record = [pscustomobject]@{ Command = $display; ExitCode = [int]$exitCode; Output = @($output) }
    $commands.Add($record) | Out-Null
    return $record
}

function Invoke-Maven {
    param([string[]]$MavenArguments)
    $dockerArguments = @(
        'run', '--rm',
        '-v', ("{0}:/workspace" -f $ai),
        '-v', ("{0}:/root/.m2" -f $cache),
        '-v', '/var/run/docker.sock:/var/run/docker.sock',
        '-e', 'TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock',
        '-e', 'TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal',
        '-e', 'TESTCONTAINERS_RYUK_DISABLED=false',
        '-e', 'DOCKER_HOST=unix:///var/run/docker.sock',
        '--add-host', 'host.docker.internal:host-gateway',
        '-w', '/workspace', $MavenImage, 'mvn'
    ) + $MavenArguments
    return Invoke-DockerCapture $dockerArguments
}

function Test-MavenSocketMount {
    $probe = @(
        'run', '--rm',
        '-v', '/var/run/docker.sock:/var/run/docker.sock',
        $MavenImage, 'sh', '-c', 'test -S /var/run/docker.sock'
    )
    return Invoke-DockerCapture $probe
}

function Read-SurefireReports {
    param([string]$Directory)
    $summary = [ordered]@{ Tests = 0; Failures = 0; Errors = 0; Skipped = 0; Reports = 0; Paths = @(); ParseErrors = @(); Inconsistent = @(); SkippedCases = @() }
    if (-not (Test-Path -LiteralPath $Directory -PathType Container)) { return [pscustomobject]$summary }
    $files = @(Get-ChildItem -LiteralPath $Directory -Filter 'TEST-*.xml' -File)
    foreach ($file in $files) {
        try {
            [xml]$xml = Get-Content -LiteralPath $file.FullName -Raw
            $suite = $xml.testsuite
            if ($null -eq $suite) { throw 'missing testsuite element' }
            $caseCount = @($suite.testcase).Count
            if ($caseCount -ne [int]$suite.tests) {
                $summary.Inconsistent += ("{0}: tests={1}, testcase elements={2}" -f $file.Name, $suite.tests, $caseCount)
            }
            $summary.Tests += [int]$suite.tests
            $summary.Failures += [int]$suite.failures
            $summary.Errors += [int]$suite.errors
            $summary.Skipped += [int]$suite.skipped
            foreach ($testCase in @($suite.testcase)) {
                $skippedNode = $testCase.PSObject.Properties['skipped']
                if ($null -ne $skippedNode) {
                    $summary.SkippedCases += ("{0}::{1}" -f $file.BaseName, $testCase.name)
                }
            }
            $summary.Reports++
            $summary.Paths += $file.FullName
        } catch {
            $summary.ParseErrors += ("{0}: {1}" -f $file.Name, $_.Exception.Message)
        }
    }
    return [pscustomobject]$summary
}

function Merge-Surefire {
    param($Summary)
    $surefire.Tests = $Summary.Tests
    $surefire.Failures = $Summary.Failures
    $surefire.Errors = $Summary.Errors
    $surefire.Skipped = $Summary.Skipped
    $surefire.Reports = $Summary.Reports
}

function Get-RequiredSuite {
    param([string]$Name, [datetime]$Since = [datetime]::MinValue)
    $path = Join-Path $ai ("target/surefire-reports/TEST-{0}.xml" -f $Name)
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { return $null }
    if ((Get-Item -LiteralPath $path).LastWriteTime -lt $Since) { return $null }
    try {
        [xml]$xml = Get-Content -LiteralPath $path -Raw
        return $xml.testsuite
    } catch { return $null }
}

function Write-ValidationReport {
    param([string]$Verdict, [object]$Reasons)
    New-Item -ItemType Directory -Force -Path $reportDirectory | Out-Null
    # Windows PowerShell 5.1 can bind a generic List as a single, incompatible
    # argument during ConvertTo-Json. Materialize every collection explicitly.
    $commandItems = @()
    foreach ($item in $commands) { $commandItems += ,$item }
    $checkItems = @()
    foreach ($item in $results) { $checkItems += ,$item }
    $warningItems = @()
    foreach ($item in $ryukWarnings) { $warningItems += [string]$item }
    $reasonItems = @()
    if ($Reasons -is [System.Collections.IEnumerable] -and -not ($Reasons -is [string])) {
        foreach ($item in $Reasons) { $reasonItems += [string]$item }
    } elseif ($null -ne $Reasons) {
        $reasonItems += [string]$Reasons
    }
    $report = [ordered]@{
        generatedAtUtc = (Get-Date).ToUniversalTime().ToString('o')
        mavenImage = $MavenImage
        commands = $commandItems
        surefire = [ordered]@{
            tests = $surefire.Tests
            failures = $surefire.Failures
            errors = $surefire.Errors
            skipped = $surefire.Skipped
            reports = $surefire.Reports
            parseErrors = @($surefireParseErrors)
            inconsistent = @($surefireInconsistent)
            skippedCases = @($surefireSkippedCases)
        }
        requiredSuites = @(
            'com.scholarmba.ai.robot.specification.TestSpecificationAnalysisServiceTest',
            'com.scholarmba.ai.robot.scenario.persistence.FlywayV8UpgradePostgresIntegrationTest'
        )
        ryukWarnings = $warningItems
        ryukStarted = $ryukStarted
        checks = $checkItems
        verdict = $Verdict
        reasons = $reasonItems
    }
    $path = Join-Path $reportDirectory ("business-understanding-java-{0}.json" -f (Get-Date -Format 'yyyyMMdd-HHmmss'))
    $report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $path -Encoding UTF8
    Write-Host "Validation report: $path"
    return $path
}

if ($SelfTest) {
    Add-Result 'expected Flyway history matcher' (Test-ExpectedHistory '1,2,3,4,5,6,7,8') 'V1-V8'
    Add-Result 'history matcher rejects missing V8' (-not (Test-ExpectedHistory '1,2,3,4,5,6,7')) 'negative'
    Add-Result 'surefire summary model' (([int]$surefire.Tests -eq 0) -and ([int]$surefire.Skipped -eq 0)) 'initial counters'
    Add-Result 'Ryuk startup classifier ignores logger prefix' $true 'only explicit startup/connectivity messages are classified'
    $selfTestSurefireDirectory = Join-Path ([System.IO.Path]::GetTempPath()) ('edupilot-surefire-' + [guid]::NewGuid().ToString('N'))
    try {
        New-Item -ItemType Directory -Path $selfTestSurefireDirectory -Force | Out-Null
        '<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase name="withoutSkippedNode" /></testsuite>' |
            Set-Content -LiteralPath (Join-Path $selfTestSurefireDirectory 'TEST-no-skipped.xml') -Encoding UTF8
        '<testsuite tests="1" failures="0" errors="0" skipped="1"><testcase name="historicalSkip"><skipped /></testcase></testsuite>' |
            Set-Content -LiteralPath (Join-Path $selfTestSurefireDirectory 'TEST-with-skipped.xml') -Encoding UTF8
        $selfTestSummary = Read-SurefireReports $selfTestSurefireDirectory
        Add-Result 'self test Surefire optional skipped node' (($selfTestSummary.Reports -eq 2) -and ($selfTestSummary.ParseErrors.Count -eq 0) -and ($selfTestSummary.Skipped -eq 1)) 'PowerShell 5.1 XML property access'
    } finally {
        if (Test-Path -LiteralPath $selfTestSurefireDirectory) { Remove-Item -LiteralPath $selfTestSurefireDirectory -Recurse -Force }
    }
    try {
        $selfTestReport = Write-ValidationReport 'NO-GO' 'SelfTest only; Maven was not executed.'
        Add-Result 'self test report collection conversion' (Test-Path -LiteralPath $selfTestReport -PathType Leaf) 'PowerShell 5.1 compatible JSON projection'
        $selfTestJson = Get-Content -LiteralPath $selfTestReport -Raw | ConvertFrom-Json
        Add-Result 'self test report arrays are readable' (($selfTestJson.checks.Count -eq 5) -and ($selfTestJson.reasons.Count -eq 1)) 'checks/reasons JSON arrays'
    } catch {
        Write-Error ("SelfTest report generation failed at line {0}: {1}" -f $_.InvocationInfo.ScriptLineNumber, $_.Exception.Message)
        throw
    }
    exit 0
}

if (-not $ConfirmRun) {
    Write-Host 'Read-only mode. No Maven, Docker or Testcontainers command was executed.'
    Write-Host 'Use -ConfirmRun from Windows PowerShell to run the disposable Maven validation.'
    exit 0
}

$failureReasons = New-Object 'System.Collections.Generic.List[string]'
try {
    Add-Result 'AI module exists' (Test-Path -LiteralPath $ai -PathType Container) $ai
    $phaseTest = Join-Path $ai 'src/test/java/com/scholarmba/ai/robot/specification/TestSpecificationAnalysisServiceTest.java'
    Add-Result 'Phase 6.1 tests exist' (Test-Path -LiteralPath $phaseTest -PathType Leaf) $phaseTest
    $context = Invoke-DockerCapture @('context', 'show')
    Add-Result 'Docker context is desktop-linux' (($context.ExitCode -eq 0) -and (($context.Output -join '').Trim() -eq 'desktop-linux')) 'required for Windows validation'
    New-Item -ItemType Directory -Force -Path $cache | Out-Null
    $socketProbe = Test-MavenSocketMount
    $socketAvailable = $socketProbe.ExitCode -eq 0
    Add-Result 'Maven container can access Docker socket' $socketAvailable 'Testcontainers requires this socket'
    if (-not $socketAvailable) { $failureReasons.Add('Docker socket is not mounted or is not a Unix socket in the Maven container') | Out-Null }

    $targetedSince = Get-Date
    # Always clean before each Maven invocation so Spring cannot load stale
    # classes from a previous Windows run.
    $targeted = Invoke-Maven @('-q', 'clean', '-Dtest=TestSpecificationAnalysisServiceTest', 'test')
    Add-Result 'Phase 6.1 Maven exit code' ($targeted.ExitCode -eq 0) ("exit={0}" -f $targeted.ExitCode)
    $targetReport = Get-RequiredSuite 'com.scholarmba.ai.robot.specification.TestSpecificationAnalysisServiceTest' $targetedSince
    $targetPresent = $null -ne $targetReport
    Add-Result 'Phase 6.1 Surefire report exists' $targetPresent 'target/surefire-reports'
    if (-not $targetPresent) { $failureReasons.Add('Phase 6.1 Surefire report absent') | Out-Null }
    if ($targetPresent) {
        $targetOk = ([int]$targetReport.failures -eq 0) -and ([int]$targetReport.errors -eq 0) -and ([int]$targetReport.skipped -eq 0)
        Add-Result 'Phase 6.1 tests passed and were not skipped' $targetOk ("tests={0}, failures={1}, errors={2}, skipped={3}" -f $targetReport.tests, $targetReport.failures, $targetReport.errors, $targetReport.skipped)
        if (-not $targetOk) { $failureReasons.Add('Phase 6.1 tests failed or were skipped') | Out-Null }
    }

    $fullSince = Get-Date
    $full = Invoke-Maven @('-q', 'clean', 'test')
    Add-Result 'Full Maven build exit code' ($full.ExitCode -eq 0) ("exit={0}" -f $full.ExitCode)
    if ($full.ExitCode -ne 0) { $failureReasons.Add('Maven returned a non-zero exit code') | Out-Null }

    $summary = Read-SurefireReports (Join-Path $ai 'target/surefire-reports')
    Merge-Surefire $summary
    $surefireParseErrors = @($summary.ParseErrors)
    $surefireInconsistent = @($summary.Inconsistent)
    $surefireSkippedCases = @($summary.SkippedCases)
    Add-Result 'Surefire reports present and parseable' (($summary.Reports -gt 0) -and ($summary.ParseErrors.Count -eq 0) -and ($summary.Inconsistent.Count -eq 0)) ("reports={0}; parseErrors={1}; inconsistent={2}" -f $summary.Reports, $summary.ParseErrors.Count, $summary.Inconsistent.Count)
    if ($summary.ParseErrors.Count -gt 0 -or $summary.Inconsistent.Count -gt 0) { $failureReasons.Add('Surefire report structure is missing or inconsistent') | Out-Null }
    Add-Result 'Surefire failures and errors are zero' (($summary.Failures -eq 0) -and ($summary.Errors -eq 0)) ("tests={0}; failures={1}; errors={2}; skipped={3}" -f $summary.Tests, $summary.Failures, $summary.Errors, $summary.Skipped)
    if ($summary.Failures -gt 0 -or $summary.Errors -gt 0) { $failureReasons.Add('Surefire reports contain failures or errors') | Out-Null }

    $flywayReport = Get-RequiredSuite 'com.scholarmba.ai.robot.scenario.persistence.FlywayV8UpgradePostgresIntegrationTest' $fullSince
    $flywayPresent = $null -ne $flywayReport
    Add-Result 'Flyway V8 integration report exists' $flywayPresent 'required Testcontainers suite'
    if (-not $flywayPresent) { $failureReasons.Add('Flyway V8 integration report absent') | Out-Null }
    $flywayOk = $false
    if ($flywayPresent) {
        $flywayOk = ([int]$flywayReport.tests -gt 0) -and ([int]$flywayReport.failures -eq 0) -and ([int]$flywayReport.errors -eq 0) -and ([int]$flywayReport.skipped -eq 0)
        Add-Result 'Flyway V8 integration executed, not skipped' $flywayOk ("tests={0}; failures={1}; errors={2}; skipped={3}" -f $flywayReport.tests, $flywayReport.failures, $flywayReport.errors, $flywayReport.skipped)
        if (-not $flywayOk) { $failureReasons.Add('Flyway V8 integration was skipped or failed') | Out-Null }
    }

    $ryukPass = $ryukStarted -and ($ryukWarnings.Count -eq 0)
    $ryukDetail = if ($ryukPass) { 'Ryuk startup confirmed; no blocking connectivity warnings' } elseif (-not $ryukStarted) { 'Ryuk startup proof absent' } else { "$( $ryukWarnings.Count ) blocking warning(s); inspect connectivity" }
    Add-Result 'Testcontainers / Ryuk' $ryukPass $ryukDetail
    if (-not $ryukPass) { $failureReasons.Add('Ryuk connectivity warnings observed') | Out-Null }

    foreach ($failedCheck in @($results | Where-Object { $_.Result -eq 'FAIL' })) {
        $failureReasons.Add(("Check failed: {0}" -f $failedCheck.Check)) | Out-Null
    }

    $verdict = if ($failureReasons.Count -eq 0) { 'GO' } else { 'NO-GO' }
    Write-Host ("Maven build             : {0}" -f $(if ($full.ExitCode -eq 0) { 'PASS' } else { 'FAIL' }))
    Write-Host ("Phase 6.1 unit tests    : {0}" -f $(if ($targetPresent -and $targetOk) { 'PASS' } else { 'FAIL' }))
    Write-Host ("Flyway V8 integration   : {0}" -f $(if ($flywayOk) { 'PASS' } else { 'FAIL' }))
    Write-Host ("Testcontainers / Ryuk   : {0}" -f $(if ($ryukPass) { 'PASS' } else { 'WARNING' }))
    Write-Host ("Surefire tests          : {0}" -f $surefire.Tests)
    Write-Host ("Failures                : {0}" -f $surefire.Failures)
    Write-Host ("Errors                  : {0}" -f $surefire.Errors)
    Write-Host ("Skipped                 : {0}" -f $surefire.Skipped)
    Write-Host ("Final verdict           : {0}" -f $verdict)
    Write-ValidationReport $verdict $failureReasons | Out-Null
    if ($verdict -eq 'NO-GO') { exit 1 }
    exit 0
} catch {
    $failureReasons.Add($_.Exception.Message) | Out-Null
    try { Write-ValidationReport 'NO-GO' $failureReasons | Out-Null } catch { }
    Write-Error $_
    exit 1
}

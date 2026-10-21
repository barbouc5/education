param(
    [string] $Suite = 'ouvrir-la-page-des-eleves-et-verifier-que-le-titre-eleves-est-affiche.robot',
    [string] $Image = 'edupilot-robot-runner:18.9.1',
    [string] $BaseUrl = 'http://host.docker.internal:4200',
    [ValidateSet('chromium', 'firefox', 'webkit')]
    [string] $Browser = 'chromium',
    [ValidateSet('true', 'false')]
    [string] $Headless = 'true',
    [ValidateRange(10, 3600)]
    [int] $TimeoutSeconds = 300,
    [string] $ResultsDirectory = '',
    [switch] $DryRun,
    [switch] $SkipBaseUrlCheck
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$e2eRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$testsDirectory = Join-Path $e2eRoot 'tests'
$resourcesDirectory = Join-Path $e2eRoot 'resources'

if ([IO.Path]::GetFileName($Suite) -ne $Suite -or
    [IO.Path]::GetExtension($Suite) -ne '.robot') {
    throw 'Suite doit etre le nom simple d un fichier .robot du repertoire e2e/tests.'
}

$suitePath = Join-Path $testsDirectory $Suite
if (-not (Test-Path -LiteralPath $suitePath -PathType Leaf)) {
    throw "Suite Robot introuvable : $suitePath"
}

if (-not $ResultsDirectory) {
    $runId = Get-Date -Format 'yyyyMMdd-HHmmss'
    $ResultsDirectory = Join-Path $e2eRoot "results\runner\$runId"
}

New-Item -ItemType Directory -Path $ResultsDirectory -Force | Out-Null
$testsDirectory = (Resolve-Path -LiteralPath $testsDirectory).Path
$resourcesDirectory = (Resolve-Path -LiteralPath $resourcesDirectory).Path
$ResultsDirectory = (Resolve-Path -LiteralPath $ResultsDirectory).Path

docker image inspect $Image *> $null
if ($LASTEXITCODE -ne 0) {
    throw "Image Robot Runner introuvable : $Image. Construisez-la avant l execution."
}

if (-not $DryRun -and -not $SkipBaseUrlCheck) {
    Write-Host "Verification de l accessibilite de $BaseUrl depuis Docker Desktop..."
    docker run --rm `
        --network bridge `
        --cap-drop ALL `
        --security-opt no-new-privileges `
        --memory 128m `
        --cpus 0.25 `
        curlimages/curl:latest `
        --silent --show-error --fail `
        --connect-timeout 5 --max-time 15 `
        $BaseUrl *> $null

    if ($LASTEXITCODE -ne 0) {
        throw "Angular n est pas accessible depuis Docker a l adresse $BaseUrl."
    }
    Write-Host 'Angular est accessible depuis Docker Desktop.'
}

$containerName = 'edupilot-robot-' + [Guid]::NewGuid().ToString('N').Substring(0, 12)
$stdoutFile = Join-Path ([IO.Path]::GetTempPath()) "$containerName.stdout.log"
$stderrFile = Join-Path ([IO.Path]::GetTempPath()) "$containerName.stderr.log"
$process = $null
$timedOut = $false

$robotArguments = @(
    '--outputdir', '/results',
    '--output', 'output.xml',
    '--log', 'log.html',
    '--report', 'report.html'
)
if ($DryRun) {
    $robotArguments += '--dryrun'
}
$robotArguments += "/tests/specs/$Suite"

$dockerArguments = @(
    'run', '--rm', '--name', $containerName,
    '--network', 'bridge',
    '--user', '1000:1000',
    '--read-only',
    '--cap-drop', 'ALL',
    '--security-opt', 'no-new-privileges',
    '--pids-limit', '256',
    '--cpus', '1.5',
    '--memory', '1g',
    '--shm-size', '512m',
    '--tmpfs', '/tmp:rw,noexec,nosuid,size=128m',
    '--env', "BASE_URL=$BaseUrl",
    '--env', "BROWSER=$Browser",
    '--env', "HEADLESS=$Headless",
    '--mount', "type=bind,source=$testsDirectory,target=/tests/specs,readonly",
    '--mount', "type=bind,source=$resourcesDirectory,target=/tests/resources,readonly",
    '--mount', "type=bind,source=$ResultsDirectory,target=/results",
    '--workdir', '/tests/specs',
    '--entrypoint', 'robot',
    $Image
) + $robotArguments

try {
    Write-Host "Execution de $Suite dans $containerName (timeout ${TimeoutSeconds}s)..."
    $process = Start-Process `
        -FilePath 'docker.exe' `
        -ArgumentList $dockerArguments `
        -RedirectStandardOutput $stdoutFile `
        -RedirectStandardError $stderrFile `
        -PassThru `
        -NoNewWindow

    if (-not $process.WaitForExit($TimeoutSeconds * 1000)) {
        $timedOut = $true
        Write-Warning "Timeout atteint. Arret du conteneur $containerName."
        docker stop --time 5 $containerName *> $null
        $process.WaitForExit(15000) | Out-Null
    }

    if (Test-Path -LiteralPath $stdoutFile) {
        Get-Content -LiteralPath $stdoutFile | Write-Host
    }
    if (Test-Path -LiteralPath $stderrFile) {
        Get-Content -LiteralPath $stderrFile | Write-Host
    }

    if ($timedOut) {
        throw "Execution Robot interrompue apres $TimeoutSeconds secondes (code 124)."
    }

    $exitCode = $process.ExitCode
    $expectedReports = @('output.xml', 'log.html', 'report.html')
    $missingReports = @($expectedReports | Where-Object {
        -not (Test-Path -LiteralPath (Join-Path $ResultsDirectory $_) -PathType Leaf)
    })

    if ($missingReports.Count -gt 0) {
        throw "Rapports Robot manquants : $($missingReports -join ', ')."
    }

    Write-Host "Rapports disponibles dans : $ResultsDirectory"
    Write-Host "Code de sortie Robot : $exitCode"
    if ($exitCode -ne 0) {
        throw "Robot Framework a echoue avec le code $exitCode."
    }
}
finally {
    if ($process -and -not $process.HasExited) {
        docker stop --time 5 $containerName *> $null
    }
    Remove-Item -LiteralPath $stdoutFile, $stderrFile -Force -ErrorAction SilentlyContinue
}

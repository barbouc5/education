# Isolated fixtures only. No Docker, HTTP or real configuration reads.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'EduPilot.Secrets.psm1') -Force -DisableNameChecking
$directory = Join-Path ([IO.Path]::GetTempPath()) ('edupilot-ops-tests-' + [guid]::NewGuid().ToString('N'))
$script:checks = 0
function Assert-Check([bool]$Condition) {
    if (-not $Condition) { throw 'Operations fixture assertion failed.' }
    $script:checks++
}
function Assert-Refused([scriptblock]$Operation, [string]$Code) {
    $refused = $false
    try { & $Operation | Out-Null } catch {
        if ($Code -eq 'IO_EXCEPTION') {
            $rootException = $_.Exception
            while ($rootException.InnerException) { $rootException = $rootException.InnerException }
            if ($rootException -isnot [IO.IOException]) { throw }
        } elseif (-not $_.Exception.Message.StartsWith($Code)) { throw }
        $refused = $true
    }
    Assert-Check $refused
}
try {
    Protect-ITDirectory $directory
    $all = @('edupilot-it-postgres','edupilot-it-suites','edupilot-it-resources','edupilot-it-results')
    Assert-Check (Assert-ITInstallationState $false $false @())
    Assert-Check (-not (Assert-ITInstallationState $true $true $all))
    Assert-Refused { Assert-ITInstallationState $false $true @() } 'EXISTING_ENVIRONMENT_SECRET_MISSING'
    Assert-Refused { Assert-ITInstallationState $false $false $all } 'EXISTING_ENVIRONMENT_SECRET_MISSING'
    Assert-Refused { Assert-ITInstallationState $true $false @() } 'EXISTING_ENVIRONMENT_STORAGE_MISSING'
    $hmac = Join-Path $directory 'hmac'
    & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmac -Create
    $prefix = Join-Path $hmac 'edupilot.robot.deterministic-preview.'
    $original = [IO.File]::ReadAllText($prefix + 'integrity-key')
    Assert-Check ([Text.Encoding]::UTF8.GetByteCount($original) -ge 32)
    & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmac -Create
    Assert-Check ([IO.File]::ReadAllText($prefix + 'integrity-key') -ceq $original)
    Assert-Refused { Write-ITNewSecretFile ($prefix + 'integrity-key') 'replacement' } 'IO_EXCEPTION'
    Rotate-ITHmac $hmac
    $previous = [IO.File]::ReadAllText($prefix + 'integrity-previous-keys').Split([char[]]'=',2)
    Assert-Check ($previous[0] -ceq 'it-design-hmac-v1')
    $base64 = $previous[1].Replace('-','+').Replace('_','/')
    while ($base64.Length % 4 -ne 0) { $base64 += '=' }
    Assert-Check ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($base64)) -ceq $original)
    Assert-Check ([IO.File]::ReadAllText($prefix + 'integrity-key') -cne $original)
    & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmac
    Write-ITNewSecretFile (Join-Path $hmac '.rotation-in-progress') 'fixture'
    Assert-Refused { Rotate-ITHmac $hmac } 'HMAC_ROTATION_INCOMPLETE'
    [IO.File]::Delete($prefix + 'integrity-key')
    Assert-Refused { & (Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1') -Directory $hmac -Create } 'Missing IT HMAC key'
    $envPath = Join-Path $directory '.env'
    Write-ITNewSecretFile $envPath "KEY='synthetic'`n"
    Assert-Check ((Read-ITEnvironment $envPath)['KEY'] -ceq 'synthetic')
    $lock = [IO.File]::Open((Join-Path $directory 'lock'), 'CreateNew','ReadWrite','None')
    try { Assert-Refused { [IO.File]::Open((Join-Path $directory 'lock'), 'Open','ReadWrite','None') } 'IO_EXCEPTION' }
    finally { $lock.Dispose() }
    Write-Host "PASS: $script:checks isolated secret lifecycle checks; no Docker, HTTP or database operations."
} finally {
    if (Test-Path $directory) { Remove-Item -LiteralPath $directory -Recurse -Force }
}

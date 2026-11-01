# Real NTFS DACL checks; Docker/HTTP lifecycle boundaries remain simulated.
# Run with Windows PowerShell 5.1 as a standard (non-elevated) user.
# No real EduPilot secrets, containers or APIs are accessed.
#Requires -Version 5.1
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT' -or $PSVersionTable.PSEdition -ne 'Desktop' -or
    $PSVersionTable.PSVersion.Major -ne 5 -or $PSVersionTable.PSVersion.Minor -ne 1) {
    throw 'Run this test with Windows PowerShell 5.1 on Windows; no simulated ACL success is allowed.'
}
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]::new($identity)
if ($principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Run from a non-elevated standard-user session, not as Administrator.'
}
Import-Module (Join-Path $PSScriptRoot 'EduPilot.Secrets.psm1') -Force -DisableNameChecking
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('edupilot-windows-acl-' + [guid]::NewGuid().ToString('N'))
$script:checks = 0
function Assert-WindowsSecret([bool]$Condition) {
    if (-not $Condition) { throw 'Windows secret DACL assertion failed.' }
    $script:checks++
}
function Assert-PrivateAcl([string]$Path, [bool]$IsDirectory) {
    $item = Get-Item -LiteralPath $Path
    $acl = $item.GetAccessControl([Security.AccessControl.AccessControlSections]::Access)
    $rules = @($acl.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier]))
    Assert-WindowsSecret ($rules.Count -eq 2)
    Assert-WindowsSecret ($acl.AreAccessRulesProtected -eq $IsDirectory)
    foreach ($sid in @($identity.User.Value, 'S-1-5-18')) {
        $matching = @($rules | Where-Object { $_.IdentityReference.Value -eq $sid })
        Assert-WindowsSecret ($matching.Count -eq 1)
        Assert-WindowsSecret ($matching[0].AccessControlType -eq 'Allow' -and
            $matching[0].FileSystemRights -eq [Security.AccessControl.FileSystemRights]::FullControl -and
            $matching[0].IsInherited -eq (-not $IsDirectory))
        if ($IsDirectory) {
            Assert-WindowsSecret ($matching[0].InheritanceFlags -eq
                [Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit' -and
                $matching[0].PropagationFlags -eq [Security.AccessControl.PropagationFlags]::None)
        }
    }
}
try {
    [IO.Directory]::CreateDirectory($fixture) | Out-Null
    $directory = [IO.DirectoryInfo]::new($fixture)
    $ownerGroup = [Security.AccessControl.AccessControlSections]'Owner,Group'
    $before = $directory.GetAccessControl($ownerGroup).GetSecurityDescriptorSddlForm($ownerGroup)
    # Existing file with inherited ACL; contents are synthetic and never printed.
    $existing = Join-Path $fixture 'existing-secret'
    [IO.File]::WriteAllText($existing, 'synthetic-existing-secret')
    $hash = (Get-FileHash -LiteralPath $existing).Hash
    Protect-ITDirectory $fixture
    Assert-PrivateAcl $fixture $true
    Assert-PrivateAcl $existing $false
    Assert-WindowsSecret ($directory.GetAccessControl($ownerGroup).GetSecurityDescriptorSddlForm($ownerGroup) -eq $before)
    $newFile = Join-Path $fixture 'new-secret'
    Write-ITNewSecretFile $newFile (New-ITSecret)
    Assert-PrivateAcl $newFile $false
    Protect-ITDirectory $fixture
    Assert-PrivateAcl $fixture $true
    Assert-WindowsSecret ((Get-FileHash -LiteralPath $existing).Hash -eq $hash)
    $hmacDirectory = Join-Path $fixture 'hmac'
    $initializer = Join-Path $PSScriptRoot 'Initialize-ITDesignKey.ps1'
    & $initializer -Directory $hmacDirectory -Create
    $key = Join-Path $hmacDirectory 'edupilot.robot.deterministic-preview.integrity-key'
    $keyHash = (Get-FileHash -LiteralPath $key).Hash
    Assert-PrivateAcl $hmacDirectory $true
    Assert-PrivateAcl $key $false
    & $initializer -Directory $hmacDirectory -Create
    Assert-WindowsSecret ((Get-FileHash -LiteralPath $key).Hash -eq $keyHash)
    & $initializer -Directory $hmacDirectory
    Assert-WindowsSecret ((Get-FileHash -LiteralPath $key).Hash -eq $keyHash)
    # A protection failure must propagate, rather than report success.
    $refused = $false
    try { Protect-ITDirectory $existing } catch { $refused = $true }
    Assert-WindowsSecret $refused
    Assert-WindowsSecret ((Get-FileHash -LiteralPath $existing).Hash -eq $hash)
    & (Join-Path $PSScriptRoot 'Test-EduPilotOperations.ps1')
    & (Join-Path $PSScriptRoot 'Test-EduPilotLifecycle.ps1')
    Write-Host "PASS: $script:checks native Windows DACL/secret checks, plus operations/lifecycle fixtures (Docker/HTTP simulated)."
} finally {
    if (Test-Path -LiteralPath $fixture) { Remove-Item -LiteralPath $fixture -Recurse -Force }
    $identity.Dispose()
}

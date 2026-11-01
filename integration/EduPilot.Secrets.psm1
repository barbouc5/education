# Internal helpers for the single EduPilot entry point. Never emit key material.
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function New-ITSecret {
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes); return [Convert]::ToBase64String($bytes) }
    finally { $rng.Dispose(); [Array]::Clear($bytes, 0, $bytes.Length) }
}

function Protect-ITDirectory([string]$Path) {
    [IO.Directory]::CreateDirectory($Path) | Out-Null
    if ($env:OS -eq 'Windows_NT') {
        $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
        $acl = [Security.AccessControl.DirectorySecurity]::new()
        # Only Access is marked modified. Do not set owner/group or read/write audit (SACL).
        # Set-Acl can persist additional descriptor sections and require SeSecurityPrivilege.
        $acl.SetAccessRuleProtection($true, $false)
        foreach ($principal in @($sid, [Security.Principal.SecurityIdentifier]::new('S-1-5-18'))) {
            $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($principal, 'FullControl',
                'ContainerInherit,ObjectInherit', 'None', 'Allow'))
        }
        $directory = [IO.DirectoryInfo]::new([IO.Path]::GetFullPath($Path))
        try {
            # .NET persists the modified Access section only; WRITE_DAC is sufficient.
            if ($PSVersionTable.PSVersion.Major -lt 6) {
                $directory.SetAccessControl($acl)
                $applied = $directory.GetAccessControl([Security.AccessControl.AccessControlSections]::Access)
            } else {
                [IO.FileSystemAclExtensions]::SetAccessControl($directory, $acl)
                $applied = [IO.FileSystemAclExtensions]::GetAccessControl($directory,
                    [Security.AccessControl.AccessControlSections]::Access)
            }
            $rules = @($applied.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier]))
            if (-not $applied.AreAccessRulesProtected -or $rules.Count -ne 2) {
                throw 'Unexpected DACL protection or rule count.'
            }
            foreach ($principal in @($sid.Value, 'S-1-5-18')) {
                $match = @($rules | Where-Object {
                    $_.IdentityReference.Value -eq $principal -and
                    $_.AccessControlType -eq 'Allow' -and -not $_.IsInherited -and
                    $_.FileSystemRights -eq [Security.AccessControl.FileSystemRights]::FullControl -and
                    $_.InheritanceFlags -eq [Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit' -and
                    $_.PropagationFlags -eq [Security.AccessControl.PropagationFlags]::None
                })
                if ($match.Count -ne 1) { throw 'Unexpected DACL access rule.' }
            }
        } catch {
            throw [InvalidOperationException]::new(
                'SECRET_DIRECTORY_DACL_FAILED: cannot apply/verify private permissions; no elevation or secret regeneration attempted.',
                $_.Exception)
        }
    } else {
        & chmod 700 -- $Path
        if ($LASTEXITCODE -ne 0) { throw 'Cannot protect secret directory.' }
    }
}

function Write-ITNewSecretFile([string]$Path, [string]$Value) {
    $stream = [IO.File]::Open($Path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try { $bytes = [Text.UTF8Encoding]::new($false).GetBytes($Value); $stream.Write($bytes, 0, $bytes.Length) }
    finally { $stream.Dispose(); if ($bytes) { [Array]::Clear($bytes, 0, $bytes.Length) } }
}

function Read-ITEnvironment([string]$Path) {
    $values = @{}
    foreach ($line in [IO.File]::ReadAllLines($Path)) {
        if ($line -match '^\s*(?:#.*)?$') { continue }
        if ($line -notmatch '^([A-Z][A-Z0-9_]*)=(.*)$') { throw 'Unsupported .env syntax; no deployment attempted.' }
        $name = $Matches[1]; $value = $Matches[2].Trim()
        if (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'"))) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        # Do not implement shell interpolation for secrets. Compose remains the authority.
        if ($value.Contains('$')) { throw 'Interpolated .env values are unsupported by the secret preflight.' }
        $values[$name] = $value
    }
    return $values
}

function Assert-ITInstallationState([bool]$EnvironmentExists, [bool]$HasState, [string[]]$ExistingVolumes) {
    $expected = @('edupilot-it-postgres', 'edupilot-it-suites', 'edupilot-it-resources', 'edupilot-it-results')
    $present = @($ExistingVolumes | Where-Object { $expected -contains $_ })
    if (-not $EnvironmentExists -and ($HasState -or $present.Count -gt 0)) {
        throw 'EXISTING_ENVIRONMENT_SECRET_MISSING: restore original secrets; initialization refused.'
    }
    if ($EnvironmentExists -and $present.Count -ne 4) {
        throw 'EXISTING_ENVIRONMENT_STORAGE_MISSING: restore the original volumes/context; no empty database created.'
    }
    return (-not $EnvironmentExists)
}

function Rotate-ITHmac([string]$Directory, [string]$FallbackKeyId = 'it-design-hmac-v1') {
    if ($Directory -match '(?i)(^|[\\/])(p37[^\\/]*|ollama-lab)([\\/]|$)') { throw 'IT-only secret directory required.' }
    $prefix = 'edupilot.robot.deterministic-preview.'
    $keyPath = Join-Path $Directory ($prefix + 'integrity-key')
    $idPath = Join-Path $Directory ($prefix + 'integrity-key-id')
    $previousPath = Join-Path $Directory ($prefix + 'integrity-previous-keys')
    $marker = Join-Path $Directory '.rotation-in-progress'
    if (Test-Path -LiteralPath $marker) { throw 'HMAC_ROTATION_INCOMPLETE: recover the protected backup before starting.' }
    $oldKey = [IO.File]::ReadAllText($keyPath)
    $oldId = $FallbackKeyId
    if (Test-Path -LiteralPath $idPath) { $oldId = [IO.File]::ReadAllText($idPath).Trim() }
    $previous = ''
    if (Test-Path -LiteralPath $previousPath) { $previous = [IO.File]::ReadAllText($previousPath).Trim() }
    if ($oldId -notmatch '^[A-Za-z0-9._-]{1,64}$' -or [Text.Encoding]::UTF8.GetByteCount($oldKey) -lt 32) { throw 'Invalid original HMAC configuration.' }
    $backup = Join-Path $Directory ('.rotation-backup-' + [guid]::NewGuid().ToString('N'))
    Protect-ITDirectory $backup
    foreach ($path in @($keyPath, $idPath, $previousPath)) {
        if (Test-Path -LiteralPath $path) { [IO.File]::Copy($path, (Join-Path $backup (Split-Path -Leaf $path)), $false) }
    }
    Write-ITNewSecretFile $marker 'Restore all files from the protected rotation backup if interrupted.'
    $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($oldKey)).TrimEnd('=').Replace('+', '-').Replace('/', '_')
    $entry = $oldId + '=' + $encoded
    if ($previous) { $entry += ',' + $previous }
    # AI must be stopped: three configtree files cannot be replaced atomically as a set.
    [IO.File]::WriteAllText($previousPath, $entry, [Text.UTF8Encoding]::new($false))
    [IO.File]::WriteAllText($keyPath, (New-ITSecret), [Text.UTF8Encoding]::new($false))
    [IO.File]::WriteAllText($idPath, ('it-design-' + [guid]::NewGuid().ToString('N')), [Text.UTF8Encoding]::new($false))
    [IO.File]::Delete($marker)
}

Export-ModuleMember -Function New-ITSecret, Protect-ITDirectory, Write-ITNewSecretFile, Read-ITEnvironment, Assert-ITInstallationState, Rotate-ITHmac

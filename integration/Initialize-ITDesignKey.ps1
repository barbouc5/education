# Windows PowerShell 5.1. No Docker/API calls and no secret output.
[CmdletBinding()]
param(
    [string]$Directory = (Join-Path (Split-Path -Parent $PSScriptRoot) '.edupilot-secrets/integration/dev-design-hmac'),
    [ValidatePattern('^[A-Za-z0-9._-]{1,64}$')][string]$KeyId = 'it-design-hmac-v1',
    [switch]$Create
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$Directory = [IO.Path]::GetFullPath($Directory)
if ($Directory -match '(?i)(^|[\\/])(p37[^\\/]*|ollama-lab)([\\/]|$)') {
    throw 'Use an IT-only directory, never P3.7 or Ollama Lab secrets.'
}
$prefix = 'edupilot.robot.deterministic-preview.'
$keyPath = Join-Path $Directory ($prefix + 'integrity-key')
$idPath = Join-Path $Directory ($prefix + 'integrity-key-id')
$previousPath = Join-Path $Directory ($prefix + 'integrity-previous-keys')

if (-not (Test-Path -LiteralPath $Directory)) {
    if (-not $Create) { throw 'IT HMAC directory missing. Restore the existing IT key or explicitly provision a first key with -Create.' }
    New-Item -ItemType Directory -Path $Directory | Out-Null
}
if (-not (Test-Path -LiteralPath $Directory -PathType Container)) { throw 'HMAC path must be a directory.' }
$existing = @(Get-ChildItem -LiteralPath $Directory -Force)
if ($existing.Count -eq 0 -and $Create) {
    # Reuse the DACL-only implementation (also used by Start/Update/Verify).
    Import-Module (Join-Path $PSScriptRoot 'EduPilot.Secrets.psm1') -DisableNameChecking
    Protect-ITDirectory $Directory
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($bytes)
        $textKey = [Convert]::ToBase64String($bytes)
        foreach ($entry in @(@{ Path=$idPath; Value=$KeyId }, @{ Path=$keyPath; Value=$textKey })) {
            $encoded = $null
            $stream = [IO.File]::Open($entry.Path, [IO.FileMode]::CreateNew,
                [IO.FileAccess]::Write, [IO.FileShare]::None)
            try {
                $encoded = [Text.Encoding]::UTF8.GetBytes($entry.Value)
                $stream.Write($encoded, 0, $encoded.Length)
            } finally {
                $stream.Dispose()
                if ($encoded) { [Array]::Clear($encoded, 0, $encoded.Length) }
            }
        }
    } finally {
        $rng.Dispose()
        [Array]::Clear($bytes, 0, $bytes.Length)
        $textKey = $null
    }
}
# Partial or invalid configuration is an error, never a reason to replace a key.
if (-not (Test-Path -LiteralPath $keyPath -PathType Leaf)) {
    throw 'Missing IT HMAC key: restore the original file; nothing was overwritten.'
}
# Match dev-design.properties: an existing ID wins; otherwise use the stable fallback.
# No ID file is created when validating an existing key-only directory.
$activeId = $KeyId
if (Test-Path -LiteralPath $idPath) {
    if (-not (Test-Path -LiteralPath $idPath -PathType Leaf)) { throw 'IT HMAC identifier must be a file.' }
    $activeId = [IO.File]::ReadAllText($idPath).Trim()
}
if ($activeId -notmatch '^[A-Za-z0-9._-]{1,64}$' -or
    [Text.Encoding]::UTF8.GetByteCount([IO.File]::ReadAllText($keyPath)) -lt 32) {
    throw 'Invalid IT HMAC identifier or key shorter than 32 UTF-8 bytes.'
}
$ids = @($activeId)
if (Test-Path -LiteralPath $previousPath) {
    $previous = [IO.File]::ReadAllText($previousPath)
    if (-not [string]::IsNullOrWhiteSpace($previous)) {
        foreach ($entry in $previous.Split(',')) {
            $parts = $entry.Split([char[]]'=', 2)
            if ($parts.Count -ne 2 -or $parts[0].Trim() -notmatch '^[A-Za-z0-9._-]{1,64}$' -or
                $ids -contains $parts[0].Trim()) { throw 'Invalid previous-key identifiers.' }
            try {
                $base64 = $parts[1].Trim().Replace('-', '+').Replace('_', '/')
                while ($base64.Length % 4 -ne 0) { $base64 += '=' }
                if ([Convert]::FromBase64String($base64).Length -lt 32) { throw 'Short previous key.' }
            } catch { throw 'Invalid previous-key encoding or length.' }
            $ids += $parts[0].Trim()
        }
    }
}
Write-Host 'IT HMAC configuration valid. Existing keys preserved; no secret displayed.'

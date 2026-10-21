[CmdletBinding()]
param(
    [string]$ScriptPath = (Join-Path $PSScriptRoot 'Test-ExecutionResilience.ps1')
)

$ErrorActionPreference = 'Stop'
$tokens = $null
$errors = $null
[void][System.Management.Automation.Language.Parser]::ParseFile(
    (Resolve-Path -LiteralPath $ScriptPath), [ref]$tokens, [ref]$errors)

if ($errors.Count -gt 0) {
    $errors | ForEach-Object { Write-Error ("{0}:{1}:{2}: {3}" -f $_.Extent.File, $_.Extent.StartLineNumber, $_.Extent.StartColumnNumber, $_.Message) }
    exit 1
}

Write-Host "PASS  Syntaxe PowerShell valide : $ScriptPath" -ForegroundColor Green
exit 0

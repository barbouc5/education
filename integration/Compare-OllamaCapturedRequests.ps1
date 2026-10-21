[CmdletBinding()]
param(
    [switch]$SelfTest,
    [switch]$ConfirmRun,
    [string]$RagOffCapture,
    [string]$RagOnCapture,
    [string]$OllamaUrl='http://127.0.0.1:11434/api/generate',
    [ValidateRange(1,600)][int]$TimeoutSeconds=180,
    [string]$OutputDirectory=(Join-Path $PSScriptRoot 'reports')
)
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
$replayScript=Join-Path $PSScriptRoot 'Replay-OllamaBusinessRequest.ps1'

function Get-Sha256Hex { param([byte[]]$Bytes) $sha=[Security.Cryptography.SHA256]::Create();try{([BitConverter]::ToString($sha.ComputeHash($Bytes))).Replace('-','').ToLowerInvariant()}finally{$sha.Dispose()} }
function Write-Utf8 { param([string]$Path,[string]$Content) $e=New-Object System.Text.UTF8Encoding($true);[IO.File]::WriteAllText($Path,$Content,$e) }
function Write-AtomicJson { param([string]$Path,$Value) New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Path)|Out-Null;$tmp="$Path.$([guid]::NewGuid().ToString('N')).tmp";Write-Utf8 $tmp ($Value|ConvertTo-Json -Depth 8);Move-Item -LiteralPath $tmp -Destination $Path -Force }
function Get-CaptureMetadata {
    param([string]$Path,[string]$RagMode)
    if(-not(Test-Path -LiteralPath $Path -PathType Leaf)){throw "Capture absente: $Path"}
    $bytes=[IO.File]::ReadAllBytes((Resolve-Path -LiteralPath $Path));$body=[Text.Encoding]::UTF8.GetString($bytes).TrimStart([char]0xFEFF)|ConvertFrom-Json
    $prompt=[string]$body.prompt;$options=$body.options
    if([string]::IsNullOrWhiteSpace($prompt)){throw "Capture invalide ($RagMode): prompt absent"}
    [pscustomobject]@{ragMode=$RagMode;requestLength=$bytes.Length;requestSha256=Get-Sha256Hex $bytes;model=[string]$body.model;stream=$body.stream;format=[string]$body.format;temperature=$(if($null -ne $options){$options.temperature}else{$null});promptLength=$prompt.Length;promptUtf8Length=([Text.Encoding]::UTF8.GetByteCount($prompt));promptSha256=Get-Sha256Hex ([Text.Encoding]::UTF8.GetBytes($prompt))}
}
function Test-CaptureMetadata { param($Value) $Value.ragMode -in @('Off','On') -and -not [string]::IsNullOrWhiteSpace($Value.model) -and $Value.stream -eq $false -and $Value.format -eq 'json' -and $Value.temperature -eq 0 -and $Value.promptLength -gt 0 -and $Value.promptUtf8Length -gt 0 -and $Value.promptSha256.Length -eq 64 }
function Invoke-Replay { param([string]$Path) @(& $replayScript -ConfirmRun -ReplayFile $Path -OllamaUrl $OllamaUrl -TimeoutSeconds $TimeoutSeconds)|Out-String|ConvertFrom-Json }

if($SelfTest){
    $root=Join-Path ([IO.Path]::GetTempPath()) ('edupilot-capture-selftest-'+[guid]::NewGuid().ToString('N'));New-Item -ItemType Directory -Path $root -Force|Out-Null
    try {$empty=@();$single=@([pscustomobject]@{id='one'});$many=@($single[0],[pscustomobject]@{id='two'});if($empty.Count -ne 0 -or $single.Count -ne 1 -or $many.Count -ne 2){throw 'SelfTest collection normalization failed'};$path=Join-Path $root 'request.json';Write-Utf8 $path '{"model":"gemma2:2b","prompt":"demande é","stream":false,"format":"json","options":{"temperature":0}}';$metadata=Get-CaptureMetadata $path 'On';if(-not(Test-CaptureMetadata $metadata) -or $metadata.promptUtf8Length -le $metadata.promptLength -or $metadata.PSObject.Properties['prompt'] -ne $null){throw 'SelfTest capture metadata failed'};$report=Join-Path $root 'report.json';Write-AtomicJson $report ([pscustomobject]@{off=$metadata;on=$metadata});$raw=Get-Content -LiteralPath $report -Raw -Encoding UTF8;$bytes=[IO.File]::ReadAllBytes($report);if($bytes[0] -ne 239 -or $bytes[1] -ne 187 -or $bytes[2] -ne 191 -or $raw -match 'demande é'){throw 'SelfTest anonymized report failed'}}finally{if(Test-Path -LiteralPath $root){Remove-Item -LiteralPath $root -Recurse -Force}}
    Write-Host 'PASS - captured Ollama request comparison self test';exit 0
}
if(-not $ConfirmRun){throw 'Utilisez -ConfirmRun après validation pour rejouer deux captures contrôlées.'}
if(-not(Test-Path -LiteralPath $replayScript -PathType Leaf)){throw "Script de replay absent: $replayScript"}
$off=Get-CaptureMetadata $RagOffCapture 'Off';$on=Get-CaptureMetadata $RagOnCapture 'On';if(-not(Test-CaptureMetadata $off) -or -not(Test-CaptureMetadata $on)){throw 'Une capture ne correspond pas au contrat generateJson EduPilot.'}
$stamp=Get-Date -Format 'yyyyMMdd-HHmmssfff';$output=Join-Path $OutputDirectory "ollama-rag-capture-comparison-$stamp.json"
$offReplay=Invoke-Replay $RagOffCapture;$onReplay=Invoke-Replay $RagOnCapture
$report=[pscustomobject]@{generatedAtUtc=(Get-Date).ToUniversalTime().ToString('o');execution='SEQUENTIAL_NO_RETRY';off=[pscustomobject]@{capture=$off;replay=$offReplay.DirectOllama};on=[pscustomobject]@{capture=$on;replay=$onReplay.DirectOllama};comparison=[pscustomobject]@{sameModel=($off.model -eq $on.model);sameGenerationParameters=($off.stream -eq $on.stream -and $off.format -eq $on.format -and $off.temperature -eq $on.temperature);samePromptSha256=($off.promptSha256 -eq $on.promptSha256)}}
Write-AtomicJson $output $report;Write-Host "Comparison report: $output"

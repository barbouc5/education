[CmdletBinding()]
param(
    [switch]$SelfTest,
    [switch]$ConfirmRun,
    [ValidateSet('MinimalRepeat','RepresentativeSequence')][string]$Experiment='MinimalRepeat',
    [ValidateRange(1,30)][int]$RepeatCount=8,
    [string]$OllamaBaseUrl='http://127.0.0.1:11434',
    [string]$Model='gemma2:2b',
    [ValidateRange(1,600)][int]$TimeoutSeconds=180
)

Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
$reportDir=Join-Path $PSScriptRoot 'reports'

function Write-Utf8 { param([string]$Path,[string]$Content) $e=New-Object System.Text.UTF8Encoding($true);[IO.File]::WriteAllText($Path,$Content,$e) }
function Write-AtomicJson { param([string]$Path,$Object) New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Path)|Out-Null;$tmp="$Path.$([guid]::NewGuid().ToString('N')).tmp";Write-Utf8 $tmp ($Object|ConvertTo-Json -Depth 8);Move-Item -LiteralPath $tmp -Destination $Path -Force }
function Get-ErrorCategory { param($ErrorRecord) if($ErrorRecord.Exception -is [TimeoutException]){'TIMEOUT'}elseif($ErrorRecord.Exception -is [Net.WebException] -and $ErrorRecord.Exception.Status -eq [Net.WebExceptionStatus]::Timeout){'TIMEOUT'}elseif($null -ne $ErrorRecord.Exception.Response){'HTTP'}else{'NETWORK'} }
function Get-OllamaAvailability {
    $tags='UNKNOWN';$models=@();$processes=@()
    try {$r=Invoke-WebRequest -UseBasicParsing -Uri "$OllamaBaseUrl/api/tags" -TimeoutSec 5 -ErrorAction Stop;if($r.StatusCode -ge 200 -and $r.StatusCode -lt 300){$tags='REACHABLE';$models=@(($r.Content|ConvertFrom-Json).models|ForEach-Object{[string]$_.name})}}catch{$tags=if($null -ne $_.Exception.Response){'HTTP_ERROR'}else{'UNREACHABLE'}}
    try {$processes=@(Get-Process -Name 'ollama','llama-server' -ErrorAction SilentlyContinue|ForEach-Object{[pscustomobject]@{name=$_.ProcessName;id=$_.Id;workingSetBytes=$_.WorkingSet64}})}catch{}
    # tags proves reachability only; it is deliberately not interpreted as generation readiness.
    [pscustomobject]@{tags=$tags;loadedModels=$models;generationReadiness='UNKNOWN';processes=$processes}
}
function New-GenerationRequest {
    param([string]$Prompt)
    $payload=[ordered]@{
        model=$Model
        prompt=$Prompt
        stream=$false
        format='json'
        options=[ordered]@{temperature=0}
    }
    $json=ConvertTo-Json -InputObject $payload -Compress
    [pscustomobject]@{ContentType='application/json; charset=utf-8';Body=[Text.Encoding]::UTF8.GetBytes($json);Json=$json}
}
function Invoke-OneGeneration { param([string]$CaseId,[string]$Prompt)
    $start=Get-Date;$request=New-GenerationRequest $Prompt
    try {$r=Invoke-WebRequest -UseBasicParsing -Method POST -Uri "$OllamaBaseUrl/api/generate" -ContentType $request.ContentType -Body $request.Body -TimeoutSec $TimeoutSeconds -ErrorAction Stop;try{$content=$r.Content|ConvertFrom-Json -ErrorAction Stop;[pscustomobject]@{caseId=$CaseId;promptLength=$Prompt.Length;durationMs=[int]((Get-Date)-$start).TotalMilliseconds;httpStatus=[int]$r.StatusCode;errorCategory=$null;responseLength=([string]$content.response).Length;startedAt=$start.ToUniversalTime().ToString('o');finishedAt=(Get-Date).ToUniversalTime().ToString('o')}}catch{[pscustomobject]@{caseId=$CaseId;promptLength=$Prompt.Length;durationMs=[int]((Get-Date)-$start).TotalMilliseconds;httpStatus=[int]$r.StatusCode;errorCategory='JSON';responseLength=$null;startedAt=$start.ToUniversalTime().ToString('o');finishedAt=(Get-Date).ToUniversalTime().ToString('o')}}
    }catch {$status=if($null -ne $_.Exception.Response){[int]$_.Exception.Response.StatusCode}else{0};[pscustomobject]@{caseId=$CaseId;promptLength=$Prompt.Length;durationMs=[int]((Get-Date)-$start).TotalMilliseconds;httpStatus=$status;errorCategory=(Get-ErrorCategory $_);responseLength=$null;startedAt=$start.ToUniversalTime().ToString('o');finishedAt=(Get-Date).ToUniversalTime().ToString('o')}}
}
function Get-ExperimentCases {
    if($Experiment -eq 'MinimalRepeat'){return @(1..$RepeatCount|ForEach-Object{[pscustomobject]@{id=('minimal-'+$_);prompt='Réponds uniquement par OK.'}})}
    $items=@(
        [pscustomobject]@{id='nav-eleves';prompt='Décris brièvement une vérification de navigation.'},
        [pscustomobject]@{id='search-students';prompt='Décris brièvement une vérification de recherche.'},
        [pscustomobject]@{id='form-invalid';prompt='Décris brièvement une vérification de validation.'},
        [pscustomobject]@{id='data-course';prompt='Consulter le cours de français et vérifier que son niveau et son enseignant sont renseignés.'}
    )
    return $items
}

if($SelfTest){
    $q=New-GenerationRequest 'é';$text=[Text.Encoding]::UTF8.GetString($q.Body);$body=$text|ConvertFrom-Json
    if($q.ContentType -ne 'application/json; charset=utf-8' -or $body.model -ne $Model -or $body.prompt -cne 'é' -or $body.stream -ne $false -or $body.format -ne 'json' -or $body.options.temperature -ne 0 -or @($body.PSObject.Properties).Count -ne 5 -or @($body.options.PSObject.Properties).Count -ne 1 -or $text -cne $q.Json -or $text -match 'keep_alive|num_ctx|num_predict'){throw 'SelfTest request contract failed'}
    $minimal=Get-ExperimentCases;if(@($minimal).Count -ne $RepeatCount -or @($minimal|Where-Object{$_.id -notmatch '^minimal-'}).Count -ne 0){throw 'SelfTest minimal sequence failed'}
    $saved=$Experiment;$Experiment='RepresentativeSequence';$sequence=Get-ExperimentCases;$Experiment=$saved;if(@($sequence).Count -lt 2 -or $sequence[-1].id -ne 'data-course'){throw 'SelfTest representative sequence failed'}
    $tmp=Join-Path ([IO.Path]::GetTempPath()) ('edupilot-ollama-selftest-'+[guid]::NewGuid().ToString('N')+'.json');$report=[pscustomobject]@{results=@([pscustomobject]@{caseId='minimal-1';promptLength=20;durationMs=1;httpStatus=0;errorCategory='TIMEOUT'},[pscustomobject]@{caseId='minimal-2';executionStatus='NOT_RUN'});availability=[pscustomobject]@{tags='REACHABLE';generationReadiness='UNKNOWN'}};Write-AtomicJson $tmp $report;$raw=Get-Content $tmp -Raw -Encoding UTF8;$bytes=[IO.File]::ReadAllBytes($tmp);if($bytes[0] -ne 239 -or $bytes[1] -ne 187 -or $bytes[2] -ne 191 -or $raw -match 'Réponds uniquement|français' -or (ConvertFrom-Json $raw).results[1].executionStatus -ne 'NOT_RUN'){throw 'SelfTest report safety failed'};Remove-Item $tmp -Force;Write-Host 'PASS - Ollama sequential diagnostic self test';exit 0
}
if(-not $ConfirmRun){Write-Host 'Préflight lecture seule. Ajoutez -ConfirmRun pour envoyer des générations séquentielles à Ollama.';exit 0}
$run=(Get-Date -Format 'yyyyMMdd-HHmmssfff')+'-'+[guid]::NewGuid().ToString('N').Substring(0,8);$path=Join-Path $reportDir "ollama-sequential-diagnostic-$run.json";$results=@();$status='COMPLETED';$before=Get-OllamaAvailability
foreach($case in @(Get-ExperimentCases)){$result=Invoke-OneGeneration $case.id $case.prompt;$results += $result; $snapshot=Get-OllamaAvailability;$result|Add-Member -NotePropertyName availabilityAfter -NotePropertyValue $snapshot -Force;Write-AtomicJson $path ([pscustomobject]@{generatedAtUtc=(Get-Date).ToUniversalTime().ToString('o');experiment=$Experiment;model=$Model;before=$before;status=$status;results=$results});if($null -ne $result.errorCategory){$status='ABORTED_TECHNICAL';break}}
Write-AtomicJson $path ([pscustomobject]@{generatedAtUtc=(Get-Date).ToUniversalTime().ToString('o');experiment=$Experiment;model=$Model;before=$before;status=$status;results=$results});Write-Host "Diagnostic report: $path";if($status -ne 'COMPLETED'){exit 1}

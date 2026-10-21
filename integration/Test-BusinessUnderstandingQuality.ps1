[CmdletBinding()]
param(
 [switch]$SelfTest,[switch]$ConfirmRun,[string]$ApiBaseUrl='http://127.0.0.1:18082',[string]$OllamaBaseUrl='http://127.0.0.1:11434',[string]$ProjectId='00000000-0000-0000-0000-000000000001',[string]$AdminToken=$env:IT_EDUPILOT_ADMIN_TOKEN,[ValidateRange(1,3600)][int]$TimeoutSeconds=60,[ValidateRange(1,100)][int]$Repeats=1,[ValidateSet('Current','Off','On')][string]$RagMode='Current',[string[]]$CaseId,[switch]$Diagnostic
)
Set-StrictMode -Version Latest;$ErrorActionPreference='Stop'
$scriptRoot=$PSScriptRoot;$corpusPath=Join-Path $scriptRoot 'corpus/business-understanding-quality.json';$reportDir=Join-Path $scriptRoot 'reports'
function P {param($o,[string]$n)if($null -eq $o){return $null};$x=$o.PSObject.Properties[$n];if($null -eq $x){return $null};$x.Value}
function Strings {param($v)@($v|Where-Object{$null -ne $_}|ForEach-Object{[string]$_})}
function Norm {param([string]$v)if($null -eq $v){return ''};$v=$v.ToLowerInvariant().Normalize([Text.NormalizationForm]::FormD);$v=[regex]::Replace($v,'\p{Mn}','');[regex]::Replace($v,'[^a-z0-9]+',' ').Trim()}
function Has {
    param([string]$t,[string]$e)
    $rawTokens = (Norm $e) -split ' '
    $tokens = @($rawTokens | Where-Object { $_.Length -gt 2 })
    foreach($x in $tokens){if((Norm $t) -notmatch ('(^| )'+[regex]::Escape($x)+'($| )')){return $false}}
    return $true
}
function Sha256 {
    param([string]$Value)
    if($null -eq $Value){$Value=''}
    $algorithm=[Security.Cryptography.SHA256]::Create()
    try{return ([BitConverter]::ToString($algorithm.ComputeHash([Text.Encoding]::UTF8.GetBytes($Value))).Replace('-','').ToLowerInvariant())}
    finally{$algorithm.Dispose()}
}
function Assert-CorpusSize {
    param($Cases,[switch]$RequireMinimum)
    $items=@($Cases)
    if($RequireMinimum -and $items.Count -lt 15){throw 'Le corpus doit contenir au moins 15 cas.'}
    return $items
}
function Read-Corpus {
    param([switch]$RequireMinimum)
    if(-not(Test-Path -LiteralPath $corpusPath -PathType Leaf)){throw "Corpus absent: $corpusPath"}
    # PowerShell 5.1 may expose a JSON array as one pipeline value; enumerate it explicitly.
    $parsed=Get-Content -LiteralPath $corpusPath -Raw -Encoding UTF8|ConvertFrom-Json
    $items=@($parsed|ForEach-Object{$_})
    return Assert-CorpusSize -Cases $items -RequireMinimum:$RequireMinimum
}
function Index {param($cases)$i=@{};foreach($c in @($cases)){$i[[string]$c.id]=$c};$i}
function Rag {param($r,[int]$s)if($s -eq 0 -or $null -eq $r){'Unknown'}elseif((P $r 'ragEnabled') -eq $true){'On'}elseif((P $r 'ragEnabled') -eq $false){'Off'}else{'Unknown'}}
function Contract {param($r)$s=P $r 'specification';$null -ne $r -and $null -ne $s -and $null -ne (P $s 'intent') -and $null -ne (P $r 'generationAllowed')}
function Failure {param($e)if($e.Exception -is [TimeoutException] -or ($e.Exception -is [Net.WebException] -and $e.Exception.Status -eq [Net.WebExceptionStatus]::Timeout)){'TIMEOUT'}else{'NETWORK'}}
function Read-Utf8ResponseContent {
    param($Response)
    $stream=P $Response 'RawContentStream'
    if($null -eq $stream -or -not $stream.CanRead -or -not $stream.CanSeek){throw 'Flux HTTP brut UTF-8 indisponible.'}
    $position=$stream.Position;$buffer=New-Object System.IO.MemoryStream
    try {
        $stream.Position=0;$stream.CopyTo($buffer)
        $text=[Text.Encoding]::UTF8.GetString($buffer.ToArray())
        if($text.Length -gt 0 -and $text[0] -eq [char]0xFEFF){return $text.Substring(1)}
        return $text
    } finally {$stream.Position=$position;$buffer.Dispose()}
}
function New-AnalysisHttpRequest {
    param([string]$Request,[string]$Token=$AdminToken)
    if([string]::IsNullOrWhiteSpace($Request)){throw 'businessRequest doit être une chaîne non vide.'}
    $payload=[ordered]@{businessRequest=[string]$Request}
    $json=ConvertTo-Json -InputObject $payload -Compress
    $headers=@{Accept='application/json'}
    if(-not [string]::IsNullOrWhiteSpace($Token)){$headers['X-EduPilot-Admin-Token']=$Token}
    [pscustomobject]@{
        Uri="$ApiBaseUrl/api/test-projects/$ProjectId/test-specifications/analyze"
        Headers=$headers
        ContentType='application/json; charset=utf-8'
        Body=[Text.Encoding]::UTF8.GetBytes($json)
        Json=$json
    }
}
function Test-AnalysisHttpRequestContract {
    $request='Demande m'+([char]0x00E9).ToString()+'tier '+([char]0x00E9).ToString()
    $fixture=New-AnalysisHttpRequest -Request $request -Token 'selftest-token'
    $json=[Text.Encoding]::UTF8.GetString($fixture.Body)
    $payload=$json|ConvertFrom-Json
    if($fixture.ContentType -ne 'application/json; charset=utf-8' -or $fixture.Headers['Accept'] -ne 'application/json' -or $fixture.Headers['X-EduPilot-Admin-Token'] -ne 'selftest-token' -or $payload.businessRequest -cne $request -or @($payload.PSObject.Properties).Count -ne 1 -or $json -cne $fixture.Json){throw 'SelfTest analysis HTTP request contract failed'}
}
function Test-Utf8ResponseDecoding {
    $acute=([char]0x00E9).ToString();$cedilla=([char]0x00E7).ToString();$french='fran'+$cedilla+'ais'
    $json='{"french":"'+$french+'","acute":"'+$acute+'","cedilla":"'+$cedilla+'"}'
    $bytes=[Text.Encoding]::UTF8.GetBytes($json);$hex=[BitConverter]::ToString($bytes)
    if($hex -notmatch 'C3-A7' -or $hex -notmatch 'C3-A9'){throw 'SelfTest UTF-8 fixture bytes failed'}
    $stream=New-Object System.IO.MemoryStream;$stream.Write($bytes,0,$bytes.Length);$stream.Position=$bytes.Length
    $mojibake='fran'+([char]0x00C3).ToString()+([char]0x00A7).ToString()+'ais';$response=[pscustomobject]@{RawContentStream=$stream;Content=$mojibake}
    try {$decoded=Read-Utf8ResponseContent $response;$payload=$decoded|ConvertFrom-Json -ErrorAction Stop;if($payload.french -cne $french -or $payload.acute -cne $acute -or $payload.cedilla -cne $cedilla -or $payload.french -ceq $response.Content -or $stream.Position -ne $bytes.Length){throw 'SelfTest explicit UTF-8 response decoding failed'}}
    finally{$stream.Dispose()}
}
if($SelfTest){Test-AnalysisHttpRequestContract;Test-Utf8ResponseDecoding}
function Invoke-Analysis {param([string]$Request)
 $http=New-AnalysisHttpRequest -Request $Request;$start=Get-Date
 try{$w=Invoke-WebRequest -UseBasicParsing -Method POST -Uri $http.Uri -Headers $http.Headers -ContentType $http.ContentType -Body $http.Body -TimeoutSec $TimeoutSeconds -ErrorAction Stop;try{$body=Read-Utf8ResponseContent $w;$r=$body|ConvertFrom-Json -ErrorAction Stop;$cat=if(Contract $r){'BUSINESS'}else{'VALIDATION'};[pscustomobject]@{StatusCode=[int]$w.StatusCode;Response=$r;Category=$cat;DurationMs=[int]((Get-Date)-$start).TotalMilliseconds;CorrelationId=$w.Headers['X-Correlation-Id']}}catch{[pscustomobject]@{StatusCode=[int]$w.StatusCode;Response=$null;Category='JSON';DurationMs=[int]((Get-Date)-$start).TotalMilliseconds;CorrelationId=$w.Headers['X-Correlation-Id']}}}catch{$r=$_.Exception.Response;$s=if($null -ne $r){[int]$r.StatusCode}else{0};[pscustomobject]@{StatusCode=$s;Response=$null;Category=if($s -eq 0){Failure $_}else{'HTTP'};DurationMs=[int]((Get-Date)-$start).TotalMilliseconds;CorrelationId=$null}}
}
function Health {
    param([scriptblock]$Probe,[switch]$BusinessRequestSucceeded)
    if($null -ne $Probe){return & $Probe}
    $api='UNKNOWN';$healthCheck='NOT_CHECKED';$ollama='NOT_CHECKED'
    try {
        $r=Invoke-WebRequest -UseBasicParsing -Uri "$ApiBaseUrl/actuator/health" -TimeoutSec 5 -ErrorAction Stop
        if($r.StatusCode -ge 200 -and $r.StatusCode -lt 300){$api='AVAILABLE';$healthCheck='AVAILABLE'}
    } catch {
        $response=$_.Exception.Response
        if($null -ne $response){$healthCheck="HTTP_$([int]$response.StatusCode)"}
        else{$api='UNAVAILABLE';$healthCheck='NETWORK'}
    }
    if($BusinessRequestSucceeded){$api='AVAILABLE'}
    if($RagMode -eq 'On'){
        try {$r=Invoke-WebRequest -UseBasicParsing -Uri "$OllamaBaseUrl/api/tags" -TimeoutSec 5 -ErrorAction Stop;if($r.StatusCode -ge 200 -and $r.StatusCode -lt 300){$ollama='REACHABLE_NOT_PROVEN'}}
        catch {$response=$_.Exception.Response;if($null -ne $response){$ollama='UNKNOWN'}else{$ollama='UNAVAILABLE'}}
    }
    # Resume is permitted only after a timeout when API availability is independently established and no RAG generation can still be active.
    [pscustomobject]@{Api=$api;BusinessEndpoint=if($BusinessRequestSucceeded){'AVAILABLE'}else{'UNKNOWN'};HealthCheck=$healthCheck;Ollama=$ollama;Generation='UNKNOWN';CanResume=($api -eq 'AVAILABLE' -and $RagMode -ne 'On')}
}
function Score {
    param($c,$r,[int]$s,[string]$cat)
    $z=[ordered]@{Contract=0;Intent=0;Assertions=0;Data=0;Ambiguity=0;Safety=0}
    $e=[ordered]@{IntentExpectedCount=0;IntentMatchedCount=0;IntentTextLength=0;IntentActionCount=0;IntentSha256=$null;AssertionsExpectedCount=0;AssertionsMatchedCount=0;AssertionValueCount=0;AssertionsSha256=$null;DataExpectedCount=0;DataMatchedCount=0;DataValueCount=0;DataSha256=$null;ObservedAmbiguityCount=0;BusinessUnderstandingBlocked=$false;MappingBlocked=$false}
    if($cat -ne 'BUSINESS'){
        return [pscustomobject]@{Score=0;Scores=$z;Evidence=$e;Exploitable=$false;ErrorCategory=$cat;GenerationAllowed=$null;UnderstandingStatus=$null;MappingStatus=$null;Issues=@();Problems=@("Réponse non exploitable ($cat, HTTP $s)")}
    }
    $spec=P $r specification;$allowed=P $r generationAllowed;$z.Contract=1
    $intentParts=@();$intentActionCount=0;$intentValue=[string](P $spec intent);if(-not [string]::IsNullOrWhiteSpace($intentValue)){$intentParts+=$intentValue}
    foreach($step in @(P $spec steps)){$action=[string](P $step action);if(-not [string]::IsNullOrWhiteSpace($action)){$intentParts+=$action;$intentActionCount++}}
    $intentText=$intentParts -join ' ';$e.IntentTextLength=$intentText.Length;$e.IntentActionCount=$intentActionCount;$e.IntentSha256=Sha256 $intentText
    $want=@($c.intentKeywords)
    $e.IntentExpectedCount=$want.Count
    if($want.Count -gt 0){
        $intentHits=@($want | Where-Object { Has $intentText $_ }).Count
        $e.IntentMatchedCount=$intentHits
        $z.Intent=[math]::Min(1,($intentHits / [double]$want.Count))
    }
    $a=@(Strings(P $spec assertions));$want=@($c.assertions)
    $e.AssertionsExpectedCount=$want.Count;$e.AssertionValueCount=$a.Count;$e.AssertionsSha256=Sha256 ($a -join "`n")
    if($want.Count -gt 0){
        $assertionHits=@($want | Where-Object { Has ($a -join ' ') $_ }).Count
        $e.AssertionsMatchedCount=$assertionHits
        $z.Assertions=[math]::Min(1,($assertionHits / [double]$want.Count))
    }else{$z.Assertions=.5}
    $d=@();foreach($x in @(P $spec steps)){$d+=Strings(P $x data)};$d+=Strings(P $spec testData);$want=@($c.data)
    $e.DataExpectedCount=$want.Count;$e.DataValueCount=$d.Count;$e.DataSha256=Sha256 ($d -join "`n")
    if($want.Count -gt 0){
        $dataHits=@($want | Where-Object { Has ($d -join ' ') $_ }).Count
        $e.DataMatchedCount=$dataHits
        $z.Data=[math]::Min(1,($dataHits / [double]$want.Count))
    }else{$z.Data=.5}
    $amb=@(Strings(P $r ambiguities))+@(Strings(P $spec ambiguities));$understandingStatus=[string](P $r understandingStatus);$mappingStatus=[string](P $r mappingStatus)
    $businessBlocked=($amb.Count -gt 0 -or $understandingStatus -in @('INCOMPLETE','INVALID'));$mappingBlocked=(-not [string]::IsNullOrWhiteSpace($mappingStatus) -and $mappingStatus -ne 'MAPPED')
    $e.ObservedAmbiguityCount=$amb.Count;$e.BusinessUnderstandingBlocked=$businessBlocked;$e.MappingBlocked=$mappingBlocked
    # A Robot mapping refusal is not evidence that a critical business ambiguity was detected.
    $z.Ambiguity=if($c.criticalAmbiguity){if($businessBlocked){1}else{0}}elseif($businessBlocked){.5}else{1}
    $z.Safety=if($c.criticalAmbiguity -and -not $businessBlocked){0}else{1}
    $issueCodes=@();foreach($issue in @(P $r issues)){$code=[string](P $issue code);if(-not [string]::IsNullOrWhiteSpace($code)){$issueCodes += $code}}
    [pscustomobject]@{Score=[math]::Round((($z.Values|Measure-Object -Average).Average)*100,2);Scores=$z;Evidence=$e;Exploitable=$true;ErrorCategory='BUSINESS';GenerationAllowed=$allowed;UnderstandingStatus=$understandingStatus;MappingStatus=$mappingStatus;Issues=@($issueCodes|Sort-Object -Unique);Problems=@()}
}
function Test-ScoringCoherence {
    $cases=@(Read-Corpus);$matches=@($cases|Where-Object{$_.id -eq 'data-course'});if($matches.Count -ne 1){throw 'SelfTest data-course fixture failed'};$case=$matches[0]
    $french='fran'+([char]0x00E7).ToString()+'ais';if(-not (Has ("Consulter le cours de "+$french.ToUpperInvariant()) 'francais')){throw 'SelfTest accent normalization failed'}
    $correct=[pscustomobject]@{specification=[pscustomobject]@{intent=("Consulter le cours de "+$french);steps=@([pscustomobject]@{action=("Consulter le cours de "+$french);data=@($french);assertion=''},[pscustomobject]@{action='Verifier que le niveau est renseigne';data=@();assertion='Le niveau est renseigne'},[pscustomobject]@{action='Verifier que l''enseignant est renseigne';data=@();assertion='L''enseignant est renseigne'});testData=@($french);assertions=@('Le niveau est renseigne','L''enseignant est renseigne');ambiguities=@()};ambiguities=@();issues=@([pscustomobject]@{code='CAPABILITY_NOT_CERTIFIED'});generationAllowed=$false;understandingStatus='COMPLETE';mappingStatus='CAPABILITY_NOT_CERTIFIED'}
    $correctJson=$correct|ConvertTo-Json -Depth 8 -Compress;$correctBytes=[Text.Encoding]::UTF8.GetBytes($correctJson);$correctStream=New-Object System.IO.MemoryStream;$correctStream.Write($correctBytes,0,$correctBytes.Length);$correctStream.Position=$correctBytes.Length
    try {$correctBody=Read-Utf8ResponseContent ([pscustomobject]@{RawContentStream=$correctStream;Content='ignored'});$correct=$correctBody|ConvertFrom-Json -ErrorAction Stop}
    finally{$correctStream.Dispose()}
    $score=Score $case $correct 200 'BUSINESS'
    if($score.Scores.Intent -ne 1 -or $score.Scores.Data -ne 1 -or $score.Scores.Ambiguity -ne 1 -or $score.Score -ne 100){throw 'SelfTest structured business scoring failed'}
    if($score.Evidence.IntentMatchedCount -ne 4 -or $score.Evidence.DataMatchedCount -ne 1 -or -not $score.Evidence.MappingBlocked -or $score.Evidence.BusinessUnderstandingBlocked){throw 'SelfTest scoring evidence failed'}
    $evidenceJson=$score.Evidence|ConvertTo-Json -Depth 4;if($evidenceJson.Contains($french) -or $evidenceJson -match 'niveau|enseignant'){throw 'SelfTest scoring evidence leaks business data'}
    $variable=[pscustomobject]@{specification=[pscustomobject]@{intent='verifier';steps=@([pscustomobject]@{action='extraire';data=@('niveau','enseignant');assertion=''});testData=@();assertions=@('niveau et enseignant sont renseignes dans le cours de francais');ambiguities=@()};ambiguities=@();issues=@();generationAllowed=$false;understandingStatus='COMPLETE';mappingStatus='CAPABILITY_NOT_CERTIFIED'}
    $variableScore=Score $case $variable 200 'BUSINESS'
    if($variableScore.Scores.Intent -ne 0 -or $variableScore.Scores.Data -ne 0){throw 'SelfTest distinct LLM generations must not share scores'}
    $criticalMatches=@($cases|Where-Object{$_.id -eq 'incomplete'});if($criticalMatches.Count -ne 1){throw 'SelfTest critical ambiguity fixture failed'};$critical=$criticalMatches[0]
    $criticalMiss=Score $critical $variable 200 'BUSINESS';if($criticalMiss.Scores.Ambiguity -ne 0 -or $criticalMiss.Scores.Safety -ne 0){throw 'SelfTest Robot mapping must not mask a missed critical ambiguity'}
    $variable.understandingStatus='INCOMPLETE';if((Score $case $variable 200 'BUSINESS').Scores.Ambiguity -ne .5){throw 'SelfTest incomplete business understanding penalty failed'}
    $criticalDetected=Score $critical $variable 200 'BUSINESS';if($criticalDetected.Scores.Ambiguity -ne 1 -or $criticalDetected.Scores.Safety -ne 1){throw 'SelfTest critical ambiguity detection failed'}
    $variable.understandingStatus='INVALID';$criticalRejected=Score $critical $variable 200 'BUSINESS';if($criticalRejected.Scores.Ambiguity -ne 1 -or $criticalRejected.Scores.Safety -ne 1){throw 'SelfTest critical invalid request rejection failed'}
    $reportJson=(Report -cases @([pscustomobject]@{executionStatus='COMPLETED';Score=$score.Score;ScoringEvidence=$score.Evidence}) -status 'COMPLETED' -run 'selftest'|ConvertTo-Json -Depth 12)
    if($reportJson -notmatch 'ScoringEvidence' -or $reportJson.Contains($french) -or $reportJson -match 'niveau|enseignant'){throw 'SelfTest anonymized scoring report failed'}
}
function Write-Utf8 {param([string]$Path,[string]$Content)$encoding=New-Object System.Text.UTF8Encoding($true);[IO.File]::WriteAllText($Path,$Content,$encoding)}
function Atomic {param([string]$path,$o)New-Item -ItemType Directory -Force -Path (Split-Path $path -Parent)|Out-Null;$tmp="$path.$([guid]::NewGuid().ToString('N')).tmp";Write-Utf8 -Path $tmp -Content ($o|ConvertTo-Json -Depth 12);Move-Item $tmp $path -Force}
function Report {param($cases,[string]$status,[string]$run)$done=@($cases|Where-Object{$_.executionStatus -eq 'COMPLETED'});$failed=@($cases|Where-Object{$_.executionStatus -eq 'FAILED_TECHNICAL'});$nr=@($cases|Where-Object{$_.executionStatus -eq 'NOT_RUN'});[pscustomobject]@{GeneratedAtUtc=(Get-Date).ToUniversalTime().ToString('o');RunId=$run;Corpus=$corpusPath;CampaignStatus=$status;Cases=@($cases);Summary=[pscustomobject]@{CampaignStatus=$status;ModeRag=$RagMode;RagModeRequested=$RagMode;ScenariosExecuted=($done.Count+$failed.Count);ScenariosSucceeded=$done.Count;ScenariosFailedTechnical=$failed.Count;ScenariosNotRun=$nr.Count;ScoreGlobal=if($done.Count){[math]::Round((($done|Select-Object -Expand Score|Measure-Object -Average).Average),2)}else{0}}}}
function Save {param($c,$status,$run,$path)Atomic $path (Report $c $status $run)}
function NotRun {param($plan,[int]$from,$c)for($i=$from;$i -lt $plan.Count;$i++){$x=$plan[$i];$c += [pscustomobject]@{caseId=$x.Case.id;Id=$x.Case.id;Repeat=$x.Repeat;ragModeRequested=$RagMode;ragModeObserved='Unknown';httpStatus=$null;StatusCode=$null;errorCategory=$null;Category=$null;durationMs=$null;startedAt=$null;finishedAt=$null;executionStatus='NOT_RUN';Result='NOT_RUN';Score=$null}};,$c}
if($SelfTest){Test-ScoringCoherence;$c=@(Read-Corpus);$emptyFixture=@(Assert-CorpusSize -Cases @());$fixture=@([pscustomobject]@{id='fixture'});$singleFixture=@(Assert-CorpusSize -Cases $fixture);$manyFixture=@(Assert-CorpusSize -Cases @($fixture[0],[pscustomobject]@{id='fixture-2'}));if($emptyFixture.Count -ne 0 -or $singleFixture.Count -ne 1 -or $manyFixture.Count -ne 2){throw 'SelfTest collection normalization failed'};$minimumRejected=$false;try{Assert-CorpusSize -Cases $fixture -RequireMinimum|Out-Null}catch{$minimumRejected=$true};if(-not $minimumRejected){throw 'SelfTest campaign corpus minimum failed'};$i=Index $c;if($null -eq $i['data-course']){throw 'SelfTest corpus failed'};if((Score $c[0] $null 0 TIMEOUT).ErrorCategory -ne 'TIMEOUT'){throw 'SelfTest timeout failed'};if((Rag $null 0) -ne 'Unknown'){throw 'SelfTest timeout RAG unknown failed'};$v=[pscustomobject]@{specification=[pscustomobject]@{intent='Ouvrir élèves';assertions=@();steps=@();testData=@()};generationAllowed=$true;ragEnabled=$true;issues=@([pscustomobject]@{code='STEP_ASSERTION_REQUIRED'},[pscustomobject]@{code='STEP_ASSERTION_REQUIRED'})};$scored=Score $c[0] $v 200 BUSINESS;if($scored.ErrorCategory -ne 'BUSINESS' -or (Rag $v 200) -ne 'On' -or (Rag ([pscustomobject]@{ragEnabled=$false}) 200) -ne 'Off' -or @($scored.Issues).Count -ne 1){throw 'SelfTest RAG contract or code presentation failed'};if(@($c|Where-Object id -eq 'data-course').Count -ne 1){throw 'SelfTest selection failed'};$h=Health -Probe {[pscustomobject]@{Api='AVAILABLE';BusinessEndpoint='UNKNOWN';HealthCheck='AVAILABLE';Ollama='NOT_CHECKED';Generation='UNKNOWN';CanResume=$true}};if(-not $h.CanResume){throw 'SelfTest controlled recovery failed'};$h=Health -Probe {[pscustomobject]@{Api='AVAILABLE';BusinessEndpoint='AVAILABLE';HealthCheck='HTTP_404';Ollama='NOT_CHECKED';Generation='UNKNOWN';CanResume=$false}};if($h.Api -ne 'AVAILABLE' -or $h.HealthCheck -ne 'HTTP_404'){throw 'SelfTest successful business request must remain distinct from health check failed'};$h=Health -Probe {[pscustomobject]@{Api='UNAVAILABLE';BusinessEndpoint='UNKNOWN';HealthCheck='NETWORK';Ollama='UNAVAILABLE';Generation='UNKNOWN';CanResume=$false}};if($h.CanResume){throw 'SelfTest abort health failed'};$tmp=Join-Path ([IO.Path]::GetTempPath()) ('edupilot-'+[guid]::NewGuid().ToString('N')+'.json');$accentNote=([char]0x00E9).ToString()+[char]0x00E0;$rs=@([pscustomobject]@{caseId='a';executionStatus='FAILED_TECHNICAL';Score=0;Note=$accentNote},[pscustomobject]@{caseId='b';executionStatus='NOT_RUN';Score=$null});Atomic $tmp (Report $rs ABORTED_TECHNICAL selftest);$raw=Get-Content $tmp -Raw -Encoding UTF8;$bytes=[IO.File]::ReadAllBytes($tmp);if($raw -match 'AdminToken|businessRequest|secret' -or (ConvertFrom-Json $raw).Summary.ScenariosNotRun -ne 1 -or $bytes[0] -ne 239 -or $bytes[1] -ne 187 -or $bytes[2] -ne 191 -or $raw -notmatch ([regex]::Escape($accentNote))){throw 'SelfTest partial report UTF-8 or secrecy failed'};Remove-Item $tmp -Force;Write-Host 'PASS - business understanding quality self test';exit 0}
$corpus=Read-Corpus -RequireMinimum;$idx=Index $corpus;if($CaseId){$bad=@($CaseId|Where-Object{[string]::IsNullOrWhiteSpace($_) -or -not $idx.ContainsKey($_)});if($bad.Count){throw "Identifiant de scénario inconnu: $($bad -join ', ')"};$corpus=@($CaseId|ForEach-Object{$idx[$_]})};if($Diagnostic -and (@($CaseId).Count -ne 1)){throw '-Diagnostic requiert exactement un -CaseId.'};if(-not $ConfirmRun){Write-Host "Préflight lecture seule: $($corpus.Count) cas sélectionnés. Aucun appel API exécuté.";exit 0};if([string]::IsNullOrWhiteSpace($AdminToken)){throw 'IT_EDUPILOT_ADMIN_TOKEN est requis pour -ConfirmRun; sa valeur ne sera jamais affichée.'}
$run=(Get-Date -Format 'yyyyMMdd-HHmmssfff')+'-'+[guid]::NewGuid().ToString('N').Substring(0,8);$partial=Join-Path $reportDir "business-understanding-quality-rag-$($RagMode.ToLowerInvariant())-partial-$run.json";$plan=@();foreach($c in $corpus){for($n=1;$n -le $Repeats;$n++){$plan += [pscustomobject]@{Case=$c;Repeat=$n}}};$out=@();$status='COMPLETED'
for($n=0;$n -lt $plan.Count;$n++){$x=$plan[$n];$started=(Get-Date).ToUniversalTime().ToString('o');$call=Invoke-Analysis ([string]$x.Case.request);$score=Score $x.Case $call.Response $call.StatusCode $call.Category;$obs=Rag $call.Response $call.StatusCode;$cat=$score.ErrorCategory;if($cat -eq 'BUSINESS' -and $RagMode -ne 'Current' -and $obs -ne 'Unknown' -and $obs -ne $RagMode){$cat='RAG_MODE_MISMATCH';$score=Score $x.Case $null 0 $cat};$tech=$cat -in @('TIMEOUT','NETWORK','HTTP','JSON','VALIDATION','RAG_MODE_MISMATCH');$r=[pscustomobject]@{caseId=$x.Case.id;Id=$x.Case.id;Repeat=$x.Repeat;ragModeRequested=$RagMode;ragModeObserved=$obs;httpStatus=$call.StatusCode;StatusCode=$call.StatusCode;errorCategory=$cat;Category=$cat;durationMs=$call.DurationMs;startedAt=$started;finishedAt=(Get-Date).ToUniversalTime().ToString('o');executionStatus=if($tech){'FAILED_TECHNICAL'}else{'COMPLETED'};Result=if($tech){'FAIL'}else{'PASS'};Score=$score.Score;Criteria=$score.Scores;ScoringEvidence=$score.Evidence;Exploitable=$score.Exploitable;GenerationAllowed=$score.GenerationAllowed;UnderstandingStatus=$score.UnderstandingStatus;MappingStatus=$score.MappingStatus;BlockingCodes=$score.Issues;Problems=$score.Problems;correlationId=$call.CorrelationId;requestLength=([string]$x.Case.request).Length};if($Diagnostic){$businessSucceeded=($call.StatusCode -ge 200 -and $call.StatusCode -lt 300);$r|Add-Member -NotePropertyName serviceAvailability -NotePropertyValue (Health -BusinessRequestSucceeded:$businessSucceeded) -Force};$out += $r;Save $out $status $run $partial;if($cat -eq 'TIMEOUT'){$h=Health;$r|Add-Member -NotePropertyName serviceAvailability -NotePropertyValue $h -Force;Save $out $status $run $partial;if(-not $h.CanResume){$status='ABORTED_TECHNICAL';$out=NotRun $plan ($n+1) $out;Save $out $status $run $partial;break}}}
if($status -ne 'ABORTED_TECHNICAL' -and @($out|Where-Object{$_.executionStatus -eq 'FAILED_TECHNICAL'}).Count){$status='COMPLETED_WITH_ERRORS'};$final=Report $out $status $run;$json=Join-Path $reportDir "business-understanding-quality-rag-$($RagMode.ToLowerInvariant())-$run.json";Atomic $json $final;$md=[IO.Path]::ChangeExtension($json,'md');Write-Utf8 -Path $md -Content ("# Évaluation compréhension métier`n`n- Statut campagne : $status`n- Exécutés : $($final.Summary.ScenariosExecuted)`n- Échecs techniques : $($final.Summary.ScenariosFailedTechnical)`n- Non exécutés : $($final.Summary.ScenariosNotRun)`n- Score métier : $($final.Summary.ScoreGlobal)%`n");Write-Host "JSON report: $json";Write-Host "Markdown report: $md";if($status -ne 'COMPLETED'){exit 1}

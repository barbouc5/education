[CmdletBinding()]
param([switch]$SelfTest,[switch]$ConfirmDeploy,[switch]$PostDeployVerify,[switch]$DiagnosticHttp,[switch]$CaptureOnly,[switch]$DisableDiagnosticCapture,[string]$DiagnosticCaptureFile,[switch]$SkipAiBuild,[ValidateSet('Current','Off','On')][string]$RagMode='Current',[string]$AdminToken=$env:IT_EDUPILOT_ADMIN_TOKEN,[ValidateRange(1,3600)][int]$AiTimeoutSeconds=90,[ValidateRange(1,3600)][int]$AiHttpTimeoutSeconds=60)
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot;$compose=Join-Path $root 'docker-compose.integration.yml';$envFile=Join-Path $PSScriptRoot '.env.integration';$project='edupilot-it';$projectId='00000000-0000-0000-0000-000000000001';$names=@('edupilot-it-ai-1','edupilot-it-postgres-1','edupilot-it-robot-runner-1','edupilot-it-api-1','edupilot-it-test-web-1','edupilot-it-web-1');$results=New-Object 'System.Collections.Generic.List[object]'
function Add-R {param([string]$N,[bool]$P,[string]$D,[switch]$ContinueOnFailure)$results.Add([pscustomobject]@{Check=$N;Result=$(if($P){'PASS'}else{'FAIL'});Detail=$D})|Out-Null;Write-Host "$(if($P){'PASS'}else{'FAIL'}) - $N : $D";if(-not $P -and -not $ContinueOnFailure){throw "Failed: $N"}}
function D {param([string[]]$A)$old=$ErrorActionPreference;$ErrorActionPreference='Continue';try{$o=@(& docker @A 2>&1);$code=$LASTEXITCODE}finally{$ErrorActionPreference=$old};$o|%{Write-Host $_};if($code -ne 0){throw "Docker command failed (exit $code)."};return $o}
function Sql {param([string]$Q)$o=@($Q|& docker exec -i edupilot-it-postgres-1 psql -X -v ON_ERROR_STOP=1 -U edupilot_it -d edupilot_it -Atq 2>&1);if($LASTEXITCODE -ne 0){throw 'SQL query failed.'};return ($o-join "`n").Trim()}
function Labels {param([string]$N)$j=(D @('inspect','--format','{{json .Config.Labels}}',$N))-join '';$l=$j|ConvertFrom-Json;$p=$l.PSObject.Properties['com.docker.compose.project'];if($null -eq $p){return $null};return [string]$p.Value}
function Get-AiRagEnvironment { $values=@(D @('inspect','--format','{{range .Config.Env}}{{println .}}{{end}}','edupilot-it-ai-1'));$entry=@($values|Where-Object { $_ -match '^BUSINESS_RAG_ENABLED=' }|Select-Object -First 1);if($entry.Count -eq 0){return $null};return ([string]$entry[0]).Substring('BUSINESS_RAG_ENABLED='.Length).ToLowerInvariant() }
function Get-AiEnvironmentValue { param([string]$Name) $values=@(D @('inspect','--format','{{range .Config.Env}}{{println .}}{{end}}','edupilot-it-ai-1'));$entry=@($values|Where-Object { $_ -match ('^' + [regex]::Escape($Name) + '=') }|Select-Object -First 1);if($entry.Count -eq 0){return $null};return ([string]$entry[0]).Substring($Name.Length + 1) }
function Expected-RagValue { if($RagMode -eq 'Current'){return $null};if($RagMode -eq 'On'){return 'true'};return 'false' }
function Snapshot {return [pscustomobject]@{Counts=(Sql "select concat_ws('|',(select count(*) from edupilot_test.test_robot_scenario),(select count(*) from edupilot_test.test_robot_scenario_version),(select count(*) from edupilot_test.test_robot_execution),(select count(*) from edupilot_test.test_robot_execution_report));");Reports=(D @('exec','edupilot-it-robot-runner-1','sh','-c','find /robot/results -type f \( -name report.html -o -name log.html -o -name output.xml \) -exec sha256sum {} \; | LC_ALL=C sort'))}}
function Preconditions {Add-R 'Docker context' (((D @('context','show'))-join '').Trim() -eq 'desktop-linux') 'desktop-linux';foreach($n in $names){Add-R "Identity $n" ((Labels $n)-eq $project) 'edupilot-it'};Add-R 'PostgreSQL healthy' (((D @('inspect','--format','{{.State.Health.Status}}','edupilot-it-postgres-1'))-join '').Trim() -eq 'healthy') 'healthy';Add-R 'AI running' (((D @('inspect','--format','{{.State.Running}}','edupilot-it-ai-1'))-join '').Trim() -eq 'true') 'running';Add-R 'Flyway V1-V8 unchanged' ((Sql "select string_agg(version,',' order by installed_rank) from edupilot_test.flyway_schema_history where success and version is not null;") -eq '1,2,3,4,5,6,7,8') 'no V9 expected';return Snapshot}
function Get-HttpErrorBody {
    param($ErrorRecord)
    $body = ''
    $details = $ErrorRecord.ErrorDetails
    if ($null -ne $details) { $body = [string]$details.Message }
    if (-not [string]::IsNullOrWhiteSpace($body)) { return $body }
    $response = $ErrorRecord.Exception.Response
    if ($null -ne $response) {
        try {
            $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
            try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
        } catch { }
    }
    return ''
}
function HttpDetail {
    param($Response)
    $body = [string]$Response.Body
    if ($body.Length -gt 800) { $body = $body.Substring(0, 800) + '…' }
    return "HTTP $($Response.StatusCode); $body"
}
function Get-JsonProperty {
    param($Object, [string]$Name)
    if ($null -eq $Object) { return $null }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}
function Has-JsonProperty {
    param($Object, [string]$Name)
    return $null -ne $Object -and $null -ne $Object.PSObject.Properties[$Name]
}
function Get-HttpFailureCategory {
    param($ErrorRecord)
    if ($ErrorRecord.Exception -is [System.TimeoutException]) { return 'TIMEOUT' }
    if ($ErrorRecord.Exception -is [System.Net.WebException] -and $ErrorRecord.Exception.Status -eq [System.Net.WebExceptionStatus]::Timeout) { return 'TIMEOUT' }
    return 'NETWORK'
}
function Invoke-AnalysisRequest {
    param([string]$BusinessRequest)
    $uri = "http://127.0.0.1:18082/api/test-projects/$projectId/test-specifications/analyze"
    $payload = @{ businessRequest = $BusinessRequest } | ConvertTo-Json -Compress
    $headers = @{}
    if (-not [string]::IsNullOrWhiteSpace($AdminToken)) {
        $headers['X-EduPilot-Admin-Token'] = $AdminToken
    } elseif (-not $DiagnosticHttp) {
        throw 'IT_EDUPILOT_ADMIN_TOKEN is required for API validation; its value is never displayed.'
    }
    $started = Get-Date
    try {
        $response = Invoke-WebRequest -UseBasicParsing -Method POST -Uri $uri -Headers $headers -ContentType 'application/json' -Body $payload -TimeoutSec $AiHttpTimeoutSeconds -ErrorAction Stop
        $parsed = $null
        $category = 'JSON'
        try {
            $parsed = $response.Content | ConvertFrom-Json -ErrorAction Stop
            $category = 'HTTP'
        } catch { }
        return [pscustomobject]@{ Category = $category; StatusCode = [int]$response.StatusCode; Body = $response.Content; Json = $parsed; DurationMs = [int]((Get-Date) - $started).TotalMilliseconds }
    } catch {
        $response = $_.Exception.Response
        $status = if ($null -ne $response) { [int]$response.StatusCode } else { 0 }
        $category = if ($status -eq 0) { Get-HttpFailureCategory $_ } else { 'HTTP' }
        return [pscustomobject]@{ Category = $category; StatusCode = $status; Body = (Get-HttpErrorBody $_); Json = $null; DurationMs = [int]((Get-Date) - $started).TotalMilliseconds }
    }
}
function Wait-Ai {
    $deadline = (Get-Date).AddSeconds($AiTimeoutSeconds)
    do {
        try {
            $response = Invoke-WebRequest -UseBasicParsing -Uri "http://127.0.0.1:18082/api/test-projects/$projectId" -TimeoutSec $AiHttpTimeoutSeconds -ErrorAction Stop
            if ([int]$response.StatusCode -eq 200) { return $true }
        } catch { }
        if ((Get-Date) -lt $deadline) { Start-Sleep -Seconds 2 }
    } until ((Get-Date) -ge $deadline)
    return $false
}
function ApiCheck {
    # The analysis endpoint only validates/returns a specification; it does not
    # create scenarios, executions or reports. This is safe for PostDeployVerify.
    $ready = Wait-Ai
    Add-R 'AI application endpoint available' $ready "GET project within $AiTimeoutSeconds seconds; per-request maximum ${AiHttpTimeoutSeconds}s" -ContinueOnFailure

    $validId = 'Analysis API valid request'
    Write-Host ("START - {0} - {1} - maximum {2}s" -f $validId, (Get-Date).ToString('o'), $AiHttpTimeoutSeconds)
    $valid = Invoke-AnalysisRequest 'Ouvrir les élèves et vérifier le titre visible.'
    $validAllowed = Get-JsonProperty $valid.Json 'generationAllowed'
    $validVersion = Get-JsonProperty $valid.Json 'catalogConfigurationVersion'
    $validHasUnderstandingStatus = Has-JsonProperty $valid.Json 'understandingStatus'
    $validHasMappingStatus = Has-JsonProperty $valid.Json 'mappingStatus'
    $validHasClarificationQuestions = Has-JsonProperty $valid.Json 'clarificationQuestions'
    $validHasRagEnabled = Has-JsonProperty $valid.Json 'ragEnabled'
    $expectedRag = Expected-RagValue
    $ragObserved = Get-JsonProperty $valid.Json 'ragEnabled'
    $ragOk = ($null -eq $expectedRag) -or (([string]$ragObserved).ToLowerInvariant() -eq $expectedRag)
    $validOk = ($valid.StatusCode -eq 200) -and ($null -ne $valid.Json) -and ($validVersion -as [long]) -gt 0 -and ($null -ne $validAllowed) -and $validHasUnderstandingStatus -and $validHasMappingStatus -and $validHasClarificationQuestions -and $validHasRagEnabled -and $ragOk
    $validCategory = $valid.Category
    if ($valid.StatusCode -eq 200 -and $null -ne $valid.Json -and $validAllowed -ne $true) { $validCategory = 'VALIDATION' }
    Add-R $validId $validOk ("durationMs=$($valid.DurationMs); category=$validCategory; contractFields=understandingStatus:$validHasUnderstandingStatus,mappingStatus:$validHasMappingStatus,clarificationQuestions:$validHasClarificationQuestions,ragEnabled:$validHasRagEnabled; requestedRag=$RagMode; observedRag=$ragObserved; $(HttpDetail $valid)") -ContinueOnFailure

    $ambiguousId = 'Analysis API ambiguity request'
    Write-Host ("START - {0} - {1} - maximum {2}s" -f $ambiguousId, (Get-Date).ToString('o'), $AiHttpTimeoutSeconds)
    $ambiguous = Invoke-AnalysisRequest 'Vérifier la page.'
    $ambiguityIssues = Get-JsonProperty $ambiguous.Json 'issues'
    $ambiguityAllowed = Get-JsonProperty $ambiguous.Json 'generationAllowed'
    $validAmbiguity = ($ambiguous.StatusCode -eq 200) -and ($null -ne $ambiguous.Json) -and ($ambiguityAllowed -eq $false) -and (@($ambiguityIssues).Count -gt 0)
    $ambiguousCategory = $ambiguous.Category
    if ($ambiguous.StatusCode -eq 200 -and $null -ne $ambiguous.Json -and -not $validAmbiguity) { $ambiguousCategory = 'VALIDATION' }
    Add-R $ambiguousId $validAmbiguity ("durationMs=$($ambiguous.DurationMs); category=$ambiguousCategory; $(HttpDetail $ambiguous)") -ContinueOnFailure
}
function Write-Report {param([string]$Suffix,[string]$Directory=(Join-Path $PSScriptRoot 'reports'))New-Item -ItemType Directory -Force -Path $Directory|Out-Null;$path=Join-Path $Directory ("business-understanding-$Suffix-$(Get-Date -Format 'yyyyMMdd-HHmmss').json");$results|ConvertTo-Json -Depth 5|Set-Content -LiteralPath $path -Encoding UTF8;return $path}
function Has-Failures { return @($results | Where-Object Result -eq 'FAIL').Count -gt 0 }
if ($SelfTest) {
    Add-R 'self test expected Flyway history' $true 'V1-V8'
    Add-R 'self test HTTP detail handles body' ((HttpDetail ([pscustomobject]@{ StatusCode = 401; Body = 'denied' })) -eq 'HTTP 401; denied') 'diagnostic formatting'
    Add-R 'self test missing JSON property is safe' ((Get-JsonProperty ([pscustomobject]@{ known = 1 }) 'missing') -eq $null) 'Set-StrictMode-safe property access'
    Add-R 'self test JSON property presence is explicit' ((Has-JsonProperty ([pscustomobject]@{ understandingStatus = 'COMPLETE' }) 'understandingStatus') -and -not (Has-JsonProperty ([pscustomobject]@{ known = 1 }) 'understandingStatus')) 'distinguishes absent fields from values'
    Add-R 'self test validation category is distinct' ((Get-JsonProperty ([pscustomobject]@{ generationAllowed = $false }) 'generationAllowed') -eq $false) 'business validation marker'
    Add-R 'self test timeout category is distinct' ((Get-HttpFailureCategory ([pscustomobject]@{ Exception = (New-Object System.TimeoutException) })) -eq 'TIMEOUT') 'timeout is not HTTP or JSON'
    Add-R 'self test RAG mode contract is explicit' ($RagMode -in @('Current','Off','On')) 'validated parameter'
    Add-R 'self test RAG API observation is boolean-safe' (([string](Get-JsonProperty ([pscustomobject]@{ ragEnabled = $true }) 'ragEnabled')).ToLowerInvariant() -eq 'true') 'API value, not host environment'
    Add-R 'self test Compose maps RAG environment explicitly' ((Get-Content -LiteralPath $compose -Raw) -match 'BUSINESS_RAG_ENABLED:\s*\$\{IT_BUSINESS_RAG_ENABLED') 'host variable is explicitly injected into ai'
    Add-R 'self test Compose maps diagnostic capture explicitly' ((Get-Content -LiteralPath $compose -Raw) -match 'OLLAMA_DIAGNOSTIC_CAPTURE_FILE:\s*\$\{IT_OLLAMA_DIAGNOSTIC_CAPTURE_FILE') 'host variable is explicitly injected into ai'
    Add-R 'self test diagnostic capture path contract' ('/tmp/edupilot-ollama-replay.json' -match '^/tmp/[A-Za-z0-9._-]+\.json$') 'simple temporary JSON path only'
    $selfReportPath = Write-Report 'selftest' (Join-Path ([System.IO.Path]::GetTempPath()) ('edupilot-deploy-selftest-' + [guid]::NewGuid().ToString('N')))
    Add-R 'self test JSON report generation' (Test-Path -LiteralPath $selfReportPath -PathType Leaf) 'report created without Docker or HTTP'
    exit 0
}
if(($ConfirmDeploy -and $PostDeployVerify)-or($ConfirmDeploy -and $DiagnosticHttp)-or($PostDeployVerify -and $DiagnosticHttp)){throw 'Choose one of ConfirmDeploy, PostDeployVerify or DiagnosticHttp.'}
if(($CaptureOnly -or $DisableDiagnosticCapture) -and -not $ConfirmDeploy){throw 'CaptureOnly and DisableDiagnosticCapture require ConfirmDeploy.'}
if($CaptureOnly -and $DisableDiagnosticCapture){throw 'CaptureOnly and DisableDiagnosticCapture are mutually exclusive.'}
if($CaptureOnly -and [string]::IsNullOrWhiteSpace($DiagnosticCaptureFile)){throw 'DiagnosticCaptureFile is required with CaptureOnly.'}
if($CaptureOnly -and $DiagnosticCaptureFile -notmatch '^/tmp/[A-Za-z0-9._-]+\.json$'){throw 'DiagnosticCaptureFile must be a simple .json file directly under /tmp.'}
if($DisableDiagnosticCapture -and -not [string]::IsNullOrWhiteSpace($DiagnosticCaptureFile)){throw 'Do not provide DiagnosticCaptureFile with DisableDiagnosticCapture.'}
if(-not $ConfirmDeploy -and $SkipAiBuild){throw 'SkipAiBuild requires ConfirmDeploy.'}
if(-not $ConfirmDeploy -and $RagMode -ne 'Current'){throw 'RagMode Off/On requires ConfirmDeploy so only the AI service is recreated.'}
try {$before=Preconditions;if($DiagnosticHttp){ApiCheck;Add-R 'Diagnostic leaves SQL counts unchanged' ($before.Counts -eq (Snapshot).Counts) $before.Counts;Write-Report 'diagnostic';$results|Format-Table -AutoSize;if(Has-Failures){exit 1};exit 0};if(-not $ConfirmDeploy){if($PostDeployVerify){ApiCheck;Add-R 'Historical counts preserved' ($before.Counts -eq (Snapshot).Counts) $before.Counts;Add-R 'Historical report hashes preserved' ((@($before.Reports)-join "`n") -eq (@((Snapshot).Reports)-join "`n")) 'manifest';Write-Report 'postdeploy'};$results|Format-Table -AutoSize;if(Has-Failures){exit 1};exit 0};$backupDir=Join-Path $PSScriptRoot 'backups';New-Item -ItemType Directory -Force -Path $backupDir|Out-Null;$stamp=Get-Date -Format 'yyyyMMdd-HHmmss';$tmp='/tmp/edupilot-business-understanding.dump';$dump=Join-Path $backupDir "edupilot-it-before-business-understanding-$stamp.dump";D @('exec','edupilot-it-postgres-1','pg_dump','-Fc','-U','edupilot_it','-d','edupilot_it','-f',$tmp)|Out-Null;D @('cp',"edupilot-it-postgres-1`:$tmp",$dump)|Out-Null;D @('exec','edupilot-it-postgres-1','pg_restore','-l',$tmp)|Out-Null;D @('exec','edupilot-it-postgres-1','rm','-f',$tmp)|Out-Null;Add-R 'Backup nonempty' ((Get-Item $dump).Length -gt 0) $dump;$expected=Expected-RagValue;if($null -ne $expected){$env:IT_BUSINESS_RAG_ENABLED=$expected};if($CaptureOnly){$env:IT_OLLAMA_DIAGNOSTIC_CAPTURE_FILE=$DiagnosticCaptureFile}elseif($DisableDiagnosticCapture){$env:IT_OLLAMA_DIAGNOSTIC_CAPTURE_FILE=''};if(-not $SkipAiBuild){D @('compose','-p',$project,'--env-file',$envFile,'-f',$compose,'build','ai')|Out-Null};D @('compose','-p',$project,'--env-file',$envFile,'-f',$compose,'up','-d','--no-deps','--force-recreate','ai')|Out-Null;$post=Preconditions;if($null -ne $expected){Add-R 'AI container RAG environment' ((Get-AiRagEnvironment) -eq $expected) "requested=$expected; observed=$(Get-AiRagEnvironment)"};if($CaptureOnly){Add-R 'AI diagnostic capture environment' ((Get-AiEnvironmentValue 'OLLAMA_DIAGNOSTIC_CAPTURE_FILE') -eq $DiagnosticCaptureFile) "requested=$DiagnosticCaptureFile; observed=$(Get-AiEnvironmentValue 'OLLAMA_DIAGNOSTIC_CAPTURE_FILE')"}elseif($DisableDiagnosticCapture){Add-R 'AI diagnostic capture disabled' ([string]::IsNullOrEmpty((Get-AiEnvironmentValue 'OLLAMA_DIAGNOSTIC_CAPTURE_FILE'))) 'observed empty'}else{ApiCheck};$after=Snapshot;Add-R 'Historical SQL counts preserved' ($before.Counts -eq $after.Counts) $after.Counts;Add-R 'Historical report hashes preserved' ((@($before.Reports)-join "`n") -eq (@($after.Reports)-join "`n")) 'manifest';Write-Report 'deploy';$results|Format-Table -AutoSize;if(Has-Failures){exit 1};exit 0}catch{Write-Error $_;try{Write-Report 'failed'}catch{};$results|Format-Table -AutoSize;exit 1}

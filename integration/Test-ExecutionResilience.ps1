[CmdletBinding()]
param(
    [string]$ApiBaseUrl = 'http://localhost:18082',
    [string]$AdminToken = $env:IT_EDUPILOT_ADMIN_TOKEN,
    [string]$StateFile = (Join-Path $PSScriptRoot '.state.json'),
    [string]$ProjectId, [string]$EnvironmentId, [string]$ScenarioId,
    [string]$PublishedVersionId, [string]$IncompatibleVersionId, [string]$ExistingExecutionId,
    [ValidateSet('STARTING','QUEUED','RUNNING','UNKNOWN','PASSED','FAILED','ERROR','TIMED_OUT')]
    [string]$ExpectedExecutionStatus = 'FAILED',
    [string]$ComposeFile = (Join-Path $PSScriptRoot '..\docker-compose.integration.yml'),
    [string]$EnvFile = (Join-Path $PSScriptRoot '.env.integration'),
    [switch]$RunMutationTests, [switch]$AllowRunnerRestart, [switch]$RunnerResilienceOnly, [switch]$SelfTest
)

# Read-only by default. Creating an execution or restarting a service requires opt-in.
$ErrorActionPreference = 'Stop'; $script:Passed = 0; $script:Failed = 0
function Assert-That { param([bool]$Condition,[string]$Message) if(-not $Condition){throw $Message} }
function Complete-Test { param([string]$Name,[scriptblock]$Body) try { & $Body; $script:Passed++; Write-Host "PASS  $Name" -ForegroundColor Green } catch { $script:Failed++; Write-Host "FAIL  $Name : $($_.Exception.Message)" -ForegroundColor Red; throw } }
function Invoke-ItApi {
    param([string]$Method,[string]$Path,[object]$Body,[int[]]$ExpectedStatus=@(200))
    $request=@{Method=$Method;Uri="$ApiBaseUrl$Path";Headers=$script:Headers;ErrorAction='Stop'}
    if($null -ne $Body){$request.ContentType='application/json';$request.Body=($Body|ConvertTo-Json -Compress -Depth 8)}
    try { Invoke-RestMethod @request } catch {
        $response=$_.Exception.Response; $status=if($null -ne $response){[int]$response.StatusCode}else{0}
        if($ExpectedStatus -contains $status){[pscustomobject]@{__ExpectedFailure=$true;StatusCode=$status}}else{throw "Échec API $Method $Path : HTTP $status"}
    }
}
function ConvertTo-ExecutionArray {
    param([object]$Response)
    if ($null -eq $Response) { return @() }

    # Windows PowerShell may adapt System.Array as a PSObject. Arrays must therefore
    # be handled before inspecting PSObject properties such as Count and Length.
    if ($Response -is [System.Array]) {
        foreach ($item in $Response) {
            ConvertTo-ExecutionArray -Response $item
        }
        return
    }
    if ($Response -is [System.Collections.IList] -and $Response -isnot [string]) {
        foreach ($item in $Response) {
            ConvertTo-ExecutionArray -Response $item
        }
        return
    }
    $properties = $Response.PSObject.Properties
    if ($properties['id'] -and $properties['scenarioVersionId']) { return @($Response) }
    foreach ($name in @('executions','content','items','results','data')) {
        $property = $properties[$name]
        if ($null -ne $property -and $null -ne $property.Value) {
            $items = @(ConvertTo-ExecutionArray -Response $property.Value)
            if ($properties['totalElements'] -and [int64]$properties['totalElements'].Value -ne $items.Count) {
                throw "Réponse paginée incomplète : totalElements=$($properties['totalElements'].Value), éléments reçus=$($items.Count). Le contrat actuel ne définit pas de pagination."
            }
            return $items
        }
    }
    $typeName = $Response.GetType().FullName
    throw "Contrat de liste d’exécutions inconnu : type [$typeName], propriétés [$($properties.Name -join ', ')]."
}
function ConvertTo-ReportArray {
    param([object]$Response)
    if ($null -eq $Response) { return @() }
    if ($Response -is [System.Array] -or ($Response -is [System.Collections.IList] -and $Response -isnot [string])) {
        foreach ($item in $Response) { ConvertTo-ReportArray -Response $item }
        return
    }
    $properties = $Response.PSObject.Properties
    if ($properties['id'] -and $properties['reportType'] -and $properties['fileReference'] -and $properties['sha256'] -and $properties['byteSize']) {
        return @($Response)
    }
    foreach ($name in @('reports','content','items','results','data')) {
        $property = $properties[$name]
        if ($null -ne $property -and $null -ne $property.Value) { return @(ConvertTo-ReportArray -Response $property.Value) }
    }
    $typeName = $Response.GetType().FullName
    throw "Contrat de liste de rapports inconnu : type [$typeName], propriétés [$($properties.Name -join ', ')]."
}
function Get-Execution { param([string]$Id) Invoke-ItApi GET "/api/test-projects/$ProjectId/robot-executions/$Id" $null }
function Get-Reports {
    param([string]$Id)
    $response = Invoke-ItApi GET "/api/test-projects/$ProjectId/robot-executions/$Id/reports" $null
    $script:LastReportListResponseType = if ($null -eq $response) { '<null>' } else { $response.GetType().FullName }
    return @(ConvertTo-ReportArray -Response $response)
}
function Get-ReportMetadataMap {
    param([object[]]$Reports)
    $expectedTypes = @('REPORT_HTML','LOG_HTML','OUTPUT_XML')
    $map = @{}
    foreach ($report in $Reports) {
        foreach ($propertyName in @('id','reportType','fileReference','sha256','byteSize')) {
            if ([string]::IsNullOrWhiteSpace([string]$report.$propertyName)) { throw "Métadonnée de rapport absente : $propertyName." }
        }
        $type = [string]$report.reportType
        if ($map.ContainsKey($type)) { throw "Type de rapport dupliqué : $type." }
        $map[$type] = "{0}|{1}|{2}|{3}" -f $report.id, $report.fileReference, $report.sha256, $report.byteSize
    }
    foreach ($type in $expectedTypes) { if (-not $map.ContainsKey($type)) { throw "Type de rapport manquant : $type." } }
    if ($map.Count -ne $expectedTypes.Count) { throw "Nombre ou types de rapports inattendus : $($map.Keys -join ', ')." }
    return $map
}
function Get-ReportDiagnostics {
    param([object[]]$Reports)
    $types = @($Reports | ForEach-Object { $_.reportType } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    "sourceType=$script:LastReportListResponseType; count=$($Reports.Count); types=$($types -join ', '); uniqueTypes=$(@($types | Select-Object -Unique).Count)"
}
function Assert-ReportMetadataPreserved {
    param([object[]]$Before, [object[]]$After)
    $beforeMap = Get-ReportMetadataMap -Reports $Before
    $afterMap = Get-ReportMetadataMap -Reports $After
    foreach ($type in $beforeMap.Keys) {
        if ($beforeMap[$type] -ne $afterMap[$type]) { throw "Métadonnées modifiées pour $type." }
    }
}
function Get-ScenarioExecutions {
    $response = Invoke-ItApi GET "/api/test-projects/$ProjectId/scenarios/$ScenarioId/executions" $null
    $script:LastExecutionListResponseType = if ($null -eq $response) { '<null>' } else { $response.GetType().FullName }
    $executions = @(ConvertTo-ExecutionArray -Response $response)
    return $executions
}
function Get-ExecutionDiagnostics {
    param([object[]]$Executions)
    $ids = @($Executions | ForEach-Object { $_.id } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    "sourceType=$script:LastExecutionListResponseType; count=$($Executions.Count); identified=$($ids.Count); uniqueIds=$(@($ids | Select-Object -Unique).Count)"
}
function Wait-Ai {
    for($attempt=1;$attempt -le 45;$attempt++){ try { Invoke-ItApi GET '/api/test-projects' $null|Out-Null; return } catch { Start-Sleep -Seconds 2 } }
    throw 'AI d’intégration non prête après 90 secondes.'
}
function Get-ComposeProjectFromLabelsJson {
    param([object]$LabelsJson)
    if ($null -eq $LabelsJson -or [string]::IsNullOrWhiteSpace([string]$LabelsJson)) {
        throw 'docker inspect n’a retourné aucun label.'
    }
    try { $labels = ([string]$LabelsJson | ConvertFrom-Json -ErrorAction Stop) }
    catch { throw 'docker inspect a retourné des labels JSON invalides.' }
    if ($null -eq $labels) { throw 'docker inspect a retourné des labels JSON vides.' }
    $property = $labels.PSObject.Properties['com.docker.compose.project']
    if ($null -eq $property -or [string]::IsNullOrWhiteSpace([string]$property.Value)) {
        throw 'Le label com.docker.compose.project est absent.'
    }
    return [string]$property.Value
}
function Assert-DockerCommandSucceeded {
    param([int]$ExitCode, [string]$Operation)
    if($ExitCode -ne 0){throw "Commande Docker échouée pendant : $Operation (code $ExitCode)."}
}
function Assert-IntegrationRunner {
    if((Split-Path -Leaf $ComposeFile) -ne 'docker-compose.integration.yml'){throw 'Le fichier Compose doit être docker-compose.integration.yml.'}
    $services=& docker compose -p edupilot-it --env-file $EnvFile -f $ComposeFile config --services
    if($LASTEXITCODE -ne 0 -or $services -notcontains 'robot-runner'){throw 'La configuration edupilot-it ne contient pas robot-runner.'}
    $id=@(& docker compose -p edupilot-it --env-file $EnvFile -f $ComposeFile ps -q robot-runner)
    Assert-DockerCommandSucceeded -ExitCode $LASTEXITCODE -Operation 'résolution du conteneur Runner edupilot-it'
    $id=@($id | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if($id.Count -ne 1){throw "Nombre de conteneurs Runner inattendu : $($id.Count)."}
    $id=[string]$id[0]
    if([string]::IsNullOrWhiteSpace($id)){throw 'Le Runner edupilot-it est introuvable.'}
    $labelsJson=@(& docker inspect --format '{{json .Config.Labels}}' $id)
    Assert-DockerCommandSucceeded -ExitCode $LASTEXITCODE -Operation 'docker inspect du Runner'
    if($labelsJson.Count -ne 1){throw "Réponse docker inspect inattendue : $($labelsJson.Count) lignes."}
    $project=Get-ComposeProjectFromLabelsJson -LabelsJson $labelsJson[0]
    if($project -ne 'edupilot-it'){throw 'Refus : le conteneur Runner ne relève pas du projet edupilot-it.'}
}

if($SelfTest){
    Complete-Test 'execution list decoder handles multiple direct executions' {
        $multiple = @([pscustomobject]@{id='a';scenarioVersionId='v'}, [pscustomobject]@{id='b';scenarioVersionId='v'})
        $decoded = @(ConvertTo-ExecutionArray -Response $multiple)
        $isExpected = $decoded.Count -eq 2
        Assert-That -Condition $isExpected -Message 'Liste multiple incorrecte.'
    }
    Complete-Test 'execution list decoder handles a System.Object array returned by a function' {
        function Get-ArrayFromFunction {
            [object[]]$array = @([pscustomobject]@{id='a';scenarioVersionId='v'}, [pscustomobject]@{id='b';scenarioVersionId='v'})
            Write-Output -NoEnumerate $array
        }
        $response = Get-ArrayFromFunction
        $decoded = @(ConvertTo-ExecutionArray -Response $response)
        $isExpected = ($response -is [System.Array]) -and ($decoded.Count -eq 2) -and ($decoded[0].id -eq 'a') -and ($decoded[1].id -eq 'b')
        Assert-That -Condition $isExpected -Message 'Tableau System.Object[] retourné par une fonction incorrectement décodé.'
    }
    Complete-Test 'execution list decoder handles a single direct execution' {
        $single = [pscustomobject]@{id='a';scenarioVersionId='v'}
        $decoded = @(ConvertTo-ExecutionArray -Response $single)
        $isExpected = $decoded.Count -eq 1
        Assert-That -Condition $isExpected -Message 'Exécution unitaire incorrecte.'
    }
    Complete-Test 'execution list decoder handles an empty list' {
        $empty = @()
        $decoded = @(ConvertTo-ExecutionArray -Response $empty)
        $isExpected = $decoded.Count -eq 0
        Assert-That -Condition $isExpected -Message 'Liste vide incorrecte.'
    }
    Complete-Test 'execution list decoder handles an execution envelope' {
        $envelope = [pscustomobject]@{executions=@([pscustomobject]@{id='a';scenarioVersionId='v'})}
        $decoded = @(ConvertTo-ExecutionArray -Response $envelope)
        $isExpected = $decoded.Count -eq 1
        Assert-That -Condition $isExpected -Message 'Enveloppe incorrecte.'
    }
    Complete-Test 'execution list decoder rejects incomplete pagination' {
        $incomplete = [pscustomobject]@{content=@([pscustomobject]@{id='a';scenarioVersionId='v'});totalElements=2}
        try { ConvertTo-ExecutionArray -Response $incomplete | Out-Null; throw 'Pagination incomplète acceptée.' }
        catch { Assert-That -Condition ($_.Exception.Message -match 'paginée incomplète') -Message 'Mauvais diagnostic de pagination.' }
    }
    Complete-Test 'report decoder handles System.Object[] and metadata comparison ignores order' {
        function New-TestReport {
            param([string]$type, [string]$id, [string]$reference, [string]$hash, [long]$size)
            [pscustomobject]@{id=$id;reportType=$type;fileReference=$reference;sha256=$hash;byteSize=$size}
        }
        function Get-ReportsFromFunction {
            [object[]]$array = @(
                (New-TestReport 'REPORT_HTML' 'r1' 'executions/x/report.html' ([string]::new('a', 64)) 10),
                (New-TestReport 'LOG_HTML' 'r2' 'executions/x/log.html' ([string]::new('b', 64)) 20),
                (New-TestReport 'OUTPUT_XML' 'r3' 'executions/x/output.xml' ([string]::new('c', 64)) 30))
            Write-Output -NoEnumerate $array
        }
        $before = @(ConvertTo-ReportArray -Response (Get-ReportsFromFunction))
        $after = @($before[2], $before[0], $before[1])
        Assert-ReportMetadataPreserved -Before $before -After $after
        Assert-That -Condition ($before.Count -eq 3 -and $after.Count -eq 3) -Message 'Tableau de rapports incorrectement décodé.'
    }
    Complete-Test 'Docker labels decoder accepts the edupilot-it project' {
        $project = Get-ComposeProjectFromLabelsJson -LabelsJson '{"com.docker.compose.project":"edupilot-it"}'
        Assert-That -Condition ($project -eq 'edupilot-it') -Message 'Label Docker valide non reconnu.'
    }
    Complete-Test 'Docker labels decoder exposes a wrong project for refusal' {
        $project = Get-ComposeProjectFromLabelsJson -LabelsJson '{"com.docker.compose.project":"another-project"}'
        Assert-That -Condition ($project -ne 'edupilot-it') -Message 'Un projet Docker différent ne serait pas détecté.'
    }
    Complete-Test 'Docker labels decoder rejects missing, invalid and null values' {
        $invalidInputs = @($null, '', 'not-json', '{}')
        foreach($input in $invalidInputs) {
            try { Get-ComposeProjectFromLabelsJson -LabelsJson $input | Out-Null; throw 'Réponse Docker invalide acceptée.' }
            catch { Assert-That -Condition ($_.Exception.Message -match 'label|labels JSON') -Message 'Réponse Docker invalide mal diagnostiquée.' }
        }
    }
    Complete-Test 'Docker command checker rejects a non-zero exit code' {
        try { Assert-DockerCommandSucceeded -ExitCode 1 -Operation 'test'; throw 'Échec Docker accepté.' }
        catch { Assert-That -Condition ($_.Exception.Message -match 'Commande Docker échouée') -Message 'Code Docker non nul mal diagnostiqué.' }
    }
    Write-Host "Résultat : PASS=$script:Passed FAIL=$script:Failed" -ForegroundColor Cyan
    if($script:Failed -gt 0){exit 1}
    exit 0
}
$syntaxCheck = Join-Path $PSScriptRoot 'Test-ExecutionResilience.Syntax.ps1'
& $syntaxCheck -ScriptPath $PSCommandPath
if($LASTEXITCODE -ne 0){ throw 'La vérification syntaxique PowerShell a échoué.' }
if([string]::IsNullOrWhiteSpace($AdminToken)){throw 'IT_EDUPILOT_ADMIN_TOKEN doit être fourni sans l’afficher.'}
if($ApiBaseUrl -notmatch '^http://(localhost|127\.0\.0\.1):18082/?$'){throw 'ApiBaseUrl doit viser exclusivement localhost:18082.'}
$script:Headers=@{'X-EduPilot-Admin-Token'=$AdminToken}
if($RunnerResilienceOnly){$AllowRunnerRestart=$true}
if(Test-Path -LiteralPath $StateFile){
    $state=Get-Content -Raw -LiteralPath $StateFile|ConvertFrom-Json
    if(-not $ProjectId){$ProjectId=$state.projectId}; if(-not $EnvironmentId){$EnvironmentId=$state.environmentId}
    if(-not $ScenarioId){$ScenarioId=$state.scenarioId}; if(-not $PublishedVersionId){$PublishedVersionId=$state.failedVersionId}; if(-not $IncompatibleVersionId){$IncompatibleVersionId=$state.publishedVersionId}
    if(-not $ExistingExecutionId){$ExistingExecutionId=$state.failedExecutionId}
}
if(-not $ProjectId){$ProjectId='00000000-0000-0000-0000-000000000001'}
if(-not $EnvironmentId){$EnvironmentId='00000000-0000-0000-0000-000000000101'}
foreach($name in 'ScenarioId','PublishedVersionId','ExistingExecutionId'){if([string]::IsNullOrWhiteSpace((Get-Variable -ValueOnly $name))){throw "Paramètre -$name requis si .state.json est absent ou incomplet."}}

Complete-Test 'AI integration endpoint is ready' { Wait-Ai }
$version=Invoke-ItApi GET "/api/test-projects/$ProjectId/scenarios/$ScenarioId/versions/$PublishedVersionId" $null
Complete-Test 'target version is PUBLISHED' { Assert-That -Condition ($version.publicationStatus -eq 'PUBLISHED') -Message 'La version ciblée doit être PUBLISHED.' }
$existing=Get-Execution $ExistingExecutionId
Complete-Test 'existing execution belongs to project and version' { Assert-That -Condition ($existing.projectId -eq $ProjectId) -Message 'Projet incohérent.'; Assert-That -Condition ($existing.scenarioVersionId -eq $PublishedVersionId) -Message 'Version incohérente.' }
Complete-Test 'existing execution has the expected persisted status' { Assert-That -Condition ($existing.status -eq $ExpectedExecutionStatus) -Message "Statut attendu : $ExpectedExecutionStatus ; obtenu : $($existing.status)." }
$reportsBefore=Get-Reports $ExistingExecutionId
Complete-Test 'historical report metadata contains the three expected types' { Get-ReportMetadataMap -Reports $reportsBefore | Out-Null }

if($RunMutationTests){
    if([string]::IsNullOrWhiteSpace($IncompatibleVersionId)){throw 'Paramètre -IncompatibleVersionId requis pour tester un conflit d’idempotence réel.'}
    $key=[guid]::NewGuid().ToString(); $path="/api/test-projects/$ProjectId/scenarios/$ScenarioId/versions/$PublishedVersionId/executions"; $body=@{environmentId=$EnvironmentId;idempotencyKey=$key}
    $before=@(Get-ScenarioExecutions); $first=Invoke-ItApi POST $path $body; $second=Invoke-ItApi POST $path $body
    Complete-Test 'sequential idempotency returns the same executions' { Assert-That -Condition ($first.id -eq $second.id) -Message 'Identifiants AI différents.'; Assert-That -Condition ($first.runnerExecutionId -eq $second.runnerExecutionId) -Message 'Identifiants Runner différents.' }
    $jobs=1..2|ForEach-Object { Start-Job -ArgumentList $ApiBaseUrl,$script:Headers,$path,$body -ScriptBlock {param($base,$headers,$requestPath,$requestBody);Invoke-RestMethod -Method POST -Uri "$base$requestPath" -Headers $headers -ContentType 'application/json' -Body ($requestBody|ConvertTo-Json -Compress)} }
    try{$parallel=@($jobs|Wait-Job|Receive-Job)}finally{$jobs|Remove-Job -Force}
    Complete-Test 'concurrent idempotency returns one AI and one Runner execution' { Assert-That -Condition (($parallel.id|Select-Object -Unique|Measure-Object).Count -eq 1) -Message 'Plusieurs exécutions AI.'; Assert-That -Condition (($parallel.runnerExecutionId|Select-Object -Unique|Measure-Object).Count -eq 1) -Message 'Plusieurs exécutions Runner.'; Assert-That -Condition ($parallel[0].id -eq $first.id) -Message 'Le claim initial n’est pas repris.' }
    $after=@(Get-ScenarioExecutions)
    Complete-Test 'idempotency creates exactly one persisted execution' {
        $beforeInfo=Get-ExecutionDiagnostics $before; $afterInfo=Get-ExecutionDiagnostics $after
        Assert-That -Condition (($after | Where-Object { $_.id -eq $first.id } | Measure-Object).Count -eq 1) -Message "Identifiant absent ou dupliqué après appel ($afterInfo)."
        Assert-That -Condition ((@($after.id | Select-Object -Unique).Count) -eq $after.Count) -Message "Doublons d’identifiant dans l’historique ($afterInfo)."
        Assert-That -Condition ($after.Count -eq ($before.Count + 1)) -Message "Nombre d’exécutions incohérent : avant $beforeInfo ; après $afterInfo."
    }
    # A different published version is deliberately used. It must be rejected after the duplicate-key lookup,
    # without launching another Runner execution.
    $incompatiblePath="/api/test-projects/$ProjectId/scenarios/$ScenarioId/versions/$IncompatibleVersionId/executions"
    $incompatible=Invoke-ItApi POST $incompatiblePath @{environmentId=$EnvironmentId;idempotencyKey=$key} @(409)
    Complete-Test 'incompatible retry is rejected without an extra execution' { Assert-That -Condition ($incompatible.__ExpectedFailure -eq $true -and $incompatible.StatusCode -eq 409) -Message 'Le conflit d’idempotence devait retourner HTTP 409.'; Assert-That -Condition ((@(Get-ScenarioExecutions)|Measure-Object).Count -eq (($after|Measure-Object).Count)) -Message 'Exécution supplémentaire.' }
}

if($AllowRunnerRestart){
    Assert-IntegrationRunner; $beforeRestart=Get-Execution $ExistingExecutionId
    & docker compose -p edupilot-it --env-file $EnvFile -f $ComposeFile restart robot-runner
    if($LASTEXITCODE -ne 0){throw 'Redémarrage du Runner d’intégration échoué.'}; Start-Sleep -Seconds 3
    $refresh=Invoke-ItApi POST "/api/test-projects/$ProjectId/robot-executions/$ExistingExecutionId/refresh" $null @(502,504)
    Complete-Test 'Runner restart does not promote lost state' { Assert-That -Condition ($refresh.__ExpectedFailure -eq $true) -Message 'Le refresh devait signaler Runner indisponible ou état perdu.' }
    $afterRestart=Get-Execution $ExistingExecutionId
    $reportsAfterRestart=Get-Reports $ExistingExecutionId
    Complete-Test 'restart preserves execution and terminal outcome' { Assert-That -Condition ($afterRestart.id -eq $beforeRestart.id) -Message 'Exécution perdue.'; Assert-That -Condition ($afterRestart.status -eq $beforeRestart.status) -Message 'Statut modifié sans preuve.' }
    Complete-Test 'restart preserves immutable report metadata' {
        $beforeInfo=Get-ReportDiagnostics $reportsBefore; $afterInfo=Get-ReportDiagnostics $reportsAfterRestart
        try { Assert-ReportMetadataPreserved -Before $reportsBefore -After $reportsAfterRestart }
        catch { throw "Rapports perdus ou modifiés : avant $beforeInfo ; après $afterInfo. $($_.Exception.Message)" }
    }
}
Write-Host "Résultat : PASS=$script:Passed FAIL=$script:Failed" -ForegroundColor Cyan
if($script:Failed -gt 0){exit 1}; exit 0

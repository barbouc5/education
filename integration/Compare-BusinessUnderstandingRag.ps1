[CmdletBinding()]
param(
    [switch]$SelfTest,
    [string]$OffReport,
    [string]$OnReport,
    [string]$OutputDirectory=(Join-Path $PSScriptRoot 'reports')
)

Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'

function Get-OptionalProperty {
    param($Object, [string]$Name)
    if ($null -eq $Object) { return $null }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}

function Get-OptionalStrings {
    param($Object, [string]$Name)
    $value = Get-OptionalProperty $Object $Name
    if ($null -eq $value) { return @() }
    return @($value | Where-Object { $null -ne $_ } | ForEach-Object { [string]$_ })
}

function Read-Report {
    param([string]$Path)
    if(-not(Test-Path -LiteralPath $Path -PathType Leaf)){throw "Rapport absent: $Path"}
    return Get-Content -LiteralPath $Path -Raw -Encoding UTF8|ConvertFrom-Json
}

function Write-Utf8 {
    param([string]$Path, [string]$Content)
    $encoding = New-Object System.Text.UTF8Encoding($true)
    [System.IO.File]::WriteAllText($Path, $Content, $encoding)
}

function Get-Delta {
    param($On, $Off, [switch]$Round)
    # Unknown is not zero: a missing value must not look like an improvement.
    if ($null -eq $On -or $null -eq $Off) { return $null }
    $value = $On - $Off
    if ($Round) { return [math]::Round($value, 2) }
    return $value
}

function Metrics {
    param($Report)
    $summary = Get-OptionalProperty $Report 'Summary'
    $cases = @(Get-OptionalProperty $Report 'Cases')
    $codes = @($cases | ForEach-Object { Get-OptionalStrings $_ 'BlockingCodes' } |
        ForEach-Object { $_ } | Group-Object | ForEach-Object {
            [pscustomobject]@{Code=$_.Name;Count=$_.Count}
        })
    $knowledgeIds = @($cases | ForEach-Object { Get-OptionalStrings $_ 'RetrievedKnowledgeIds' } |
        ForEach-Object { $_ } | Sort-Object -Unique)
    return [pscustomobject]@{
        ScoreGlobal = Get-OptionalProperty $summary 'ScoreGlobal'
        ComprehensionsCompletes = Get-OptionalProperty $summary 'ComprehensionsCompletes'
        MappingsComplets = Get-OptionalProperty $summary 'MappingsComplets'
        ReponsesBloqueesJustement = Get-OptionalProperty $summary 'ReponsesBloqueesJustement'
        ReponsesIncorrectementBloquees = Get-OptionalProperty $summary 'ReponsesIncorrectementBloquees'
        AmbiguitiesCritiquesDetectees = Get-OptionalProperty $summary 'AmbiguitiesCritiquesDetectees'
        InventionsAcceptees = Get-OptionalProperty $summary 'InventionsAcceptees'
        DureeMoyenneMs = Get-OptionalProperty $summary 'DureeMoyenneMs'
        DureeRecuperationMoyenneMs = Get-OptionalProperty $summary 'DureeRecuperationMoyenneMs'
        Codes = $codes
        KnowledgeIds = $knowledgeIds
    }
}

if($SelfTest){
    $summary=[pscustomobject]@{ScoreGlobal=1;ComprehensionsCompletes=0;MappingsComplets=0;ReponsesBloqueesJustement=1;ReponsesIncorrectementBloquees=0;AmbiguitiesCritiquesDetectees=1;InventionsAcceptees=0;DureeMoyenneMs=10;DureeRecuperationMoyenneMs=1}
    $missing=[pscustomobject]@{Summary=$summary;Cases=@([pscustomobject]@{BlockingCodes=@('X')})}
    $nullValue=[pscustomobject]@{Summary=$summary;Cases=@([pscustomobject]@{BlockingCodes=$null;RetrievedKnowledgeIds=$null})}
    $empty=[pscustomobject]@{Summary=$summary;Cases=@([pscustomobject]@{BlockingCodes=@();RetrievedKnowledgeIds=@()})}
    $many=[pscustomobject]@{Summary=$summary;Cases=@([pscustomobject]@{BlockingCodes=@('X','X');RetrievedKnowledgeIds=@('catalog:1:a','catalog:1:b')},[pscustomobject]@{RetrievedKnowledgeIds=@('catalog:1:a')})}
    if((Metrics $missing).Codes[0].Code -ne 'X'){throw 'SelfTest missing optional property failed'}
    if(@((Metrics $nullValue).KnowledgeIds).Count -ne 0){throw 'SelfTest null optional property failed'}
    if(@((Metrics $empty).KnowledgeIds).Count -ne 0){throw 'SelfTest empty optional property failed'}
    if(@((Metrics $many).KnowledgeIds).Count -ne 2){throw 'SelfTest multiple knowledge identifiers failed'}
    $matchingCodeCount = @((Metrics $many).Codes | Where-Object { $_.Code -eq 'X' -and $_.Count -eq 2 }).Count
    if($matchingCodeCount -ne 1){throw 'SelfTest blocking codes failed'}
    if($null -ne (Get-Delta 1 $null -Round)){throw 'SelfTest missing metric must remain unknown'}
    $resilient=[pscustomobject]@{CampaignStatus='ABORTED_TECHNICAL';Summary=[pscustomobject]@{CampaignStatus='ABORTED_TECHNICAL';ScoreGlobal=0;ScenariosExecuted=1;ScenariosFailedTechnical=1;ScenariosNotRun=14};Cases=@([pscustomobject]@{caseId='data-course';executionStatus='FAILED_TECHNICAL';errorCategory='TIMEOUT';ragModeObserved='Unknown';BlockingCodes=@()})}
    if((Metrics $resilient).ScoreGlobal -ne 0){throw 'SelfTest resilient report compatibility failed'}
    Write-Host 'PASS - comparison self test'
    exit 0
}

if([string]::IsNullOrWhiteSpace($OffReport)-or [string]::IsNullOrWhiteSpace($OnReport)){throw 'OffReport and OnReport are required.'}
$off=Metrics (Read-Report $OffReport)
$on=Metrics (Read-Report $OnReport)
New-Item -ItemType Directory -Force -Path $OutputDirectory|Out-Null
$stamp=Get-Date -Format 'yyyyMMdd-HHmmss'
$out=Join-Path $OutputDirectory "business-understanding-quality-rag-ab-$stamp.json"
[pscustomobject]@{
    GeneratedAtUtc=(Get-Date).ToUniversalTime().ToString('o');Off=$off;On=$on
    Delta=[pscustomobject]@{
        ScoreGlobal=Get-Delta $on.ScoreGlobal $off.ScoreGlobal -Round
        ComprehensionsCompletes=Get-Delta $on.ComprehensionsCompletes $off.ComprehensionsCompletes
        MappingsComplets=Get-Delta $on.MappingsComplets $off.MappingsComplets
        DureeMoyenneMs=Get-Delta $on.DureeMoyenneMs $off.DureeMoyenneMs -Round
    }
}|ConvertTo-Json -Depth 8|ForEach-Object { Write-Utf8 -Path $out -Content $_ }
Write-Host "A/B report: $out"

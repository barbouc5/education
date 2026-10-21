[CmdletBinding()]
param(
    [string]$ComposeFile = (Join-Path $PSScriptRoot '..\docker-compose.integration.yml'),
    [string]$EnvFile = (Join-Path $PSScriptRoot '.env.integration'),
    [int]$MinimumFreeGiB = 8
)

$ErrorActionPreference = 'Stop'
$activeVolumes = @('postgres_data', 'edupilot-robot-suites', 'edupilot-robot-resources', 'edupilot-robot-results')
$expectedVolumes = @('edupilot-it-postgres', 'edupilot-it-suites', 'edupilot-it-resources', 'edupilot-it-results')

if (-not (Test-Path -LiteralPath $ComposeFile)) { throw "Compose introuvable : $ComposeFile" }
if (-not (Test-Path -LiteralPath $EnvFile)) { throw "Fichier d’environnement introuvable : $EnvFile" }

# Docker Compose validates interpolation without printing the resolved secret values.
& docker compose -p edupilot-it --env-file $EnvFile -f $ComposeFile config --quiet
if ($LASTEXITCODE -ne 0) { throw 'La configuration Compose d’intégration est invalide.' }

$envLines = Get-Content -LiteralPath $EnvFile
$privatePath = (($envLines | Where-Object { $_ -match '^IT_RUNNER_ED25519_PRIVATE_DER=' }) -replace '^IT_RUNNER_ED25519_PRIVATE_DER=', '').Trim()
$publicPath = (($envLines | Where-Object { $_ -match '^IT_RUNNER_ED25519_PUBLIC_DER=' }) -replace '^IT_RUNNER_ED25519_PUBLIC_DER=', '').Trim()
if ([string]::IsNullOrWhiteSpace($privatePath) -or -not (Test-Path -LiteralPath $privatePath)) { throw 'Clé privée de test absente.' }
if ([string]::IsNullOrWhiteSpace($publicPath) -or -not (Test-Path -LiteralPath $publicPath)) { throw 'Clé publique de test absente.' }

$composeText = Get-Content -Raw -LiteralPath $ComposeFile
foreach ($name in $activeVolumes) { if ($composeText -match [regex]::Escape($name)) { throw "Référence à un volume actif interdite : $name" } }
foreach ($name in $expectedVolumes) { if ($composeText -notmatch [regex]::Escape($name)) { throw "Volume d’intégration manquant : $name" } }
if ($composeText -match 'edupilot-network') { throw 'Le réseau actif ne doit pas être référencé.' }

$dockerInfo = & docker system df --format '{{json .}}' 2>$null
if (-not $dockerInfo) { throw 'docker system df est indisponible.' }
$dfOutput = @(docker run --rm alpine:3.20 df -Pk /)

if ($LASTEXITCODE -ne 0 -or $dfOutput.Count -lt 2) {
    throw "Impossible de mesurer l'espace disque Docker."
}

$columns = $dfOutput[-1].Trim() -split '\s+'

if ($columns.Count -lt 6 -or $columns[3] -notmatch '^\d+$') {
    throw "Format de sortie Docker df invalide."
}

$freeGiB = [math]::Round(
    [double]::Parse(
        $columns[3],
        [System.Globalization.CultureInfo]::InvariantCulture
    ) / 1048576,
    2
)
if ($freeGiB -lt $MinimumFreeGiB) { throw "Espace Docker insuffisant : $freeGiB GiB libres, minimum $MinimumFreeGiB GiB." }

Write-Host "Isolation valide ; espace Docker disponible : $freeGiB GiB. Aucun conteneur n’a été démarré."

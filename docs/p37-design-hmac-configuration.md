# P3.7 — Clé persistante des preuves de conception

Cette procédure prépare uniquement `edupilot-p37`. Aucun déploiement n’a été exécuté. Les commandes de provisionnement ci-dessous sont destinées à Windows PowerShell 5.1 ou PowerShell 7 sous Windows ; elles n’ont pas été exécutées dans le Sandbox.

## Montage et propriétés

Seul `services.ai` de `docker-compose.p37.e2e.yml` change :

```yaml
environment:
  SPRING_CONFIG_IMPORT: configtree:/run/secrets/p37-design/
  DETERMINISTIC_PREVIEW_INTEGRITY_KEY_ID: p37-design-hmac-v1
volumes:
  - type: bind
    source: ${P37_DESIGN_HMAC_DIRECTORY:?provision the external P3.7 HMAC directory and set P37_DESIGN_HMAC_DIRECTORY}
    target: /run/secrets/p37-design
    read_only: true
    bind:
      create_host_path: false
```

Les volumes et secrets déjà déclarés pour `ai`, notamment la clé publique V4, sont conservés lors de la fusion Compose. Les configurations historiques ne sont pas modifiées. Le Runner reste derrière le sentinel par défaut ; ne pas définir `P37_ROBOT_RUNNER_URL` vers un Runner pour ces vérifications.

Le fichier externe obligatoire est :

```text
%LOCALAPPDATA%\EduPilot\secrets\p37-design-hmac\
  edupilot.robot.deterministic-preview.integrity-key
```

Spring Boot importe ce nom de fichier comme propriété `edupilot.robot.deterministic-preview.integrity-key`. La clé n’est ni intégrée à l’image ni transmise dans une variable du conteneur. Il s’agit d’un répertoire de secrets monté par bind, pas d’un stockage chiffré Docker Swarm. Le montage est en lecture seule côté conteneur ; la protection et la sauvegarde du fichier hôte restent nécessaires.

L’import n’est pas `optional:` : un répertoire absent bloque le démarrage. `create_host_path: false` empêche Docker de créer silencieusement un répertoire vide. Si le répertoire existe mais que le fichier de clé manque ou contient une clé trop courte, le contrôle Java existant continue à refuser la signature ; aucune clé de secours n’est créée.

## Provisionnement unique Windows, sans affichage de la clé

Exécuter depuis la racine du dépôt, dans le terminal Windows utilisé pour Docker Desktop. Ne pas exécuter ce bloc dans une transcription de session ou un outil qui capture les variables locales. Le script ne demande ni ne lit les secrets existants. Il conserve tout fichier de clé déjà présent et utilise `CreateNew` pour empêcher son écrasement, même en cas d’exécution concurrente.

```powershell
$ErrorActionPreference = 'Stop'
if (-not $env:LOCALAPPDATA) { throw 'LOCALAPPDATA absent : utiliser une session Windows.' }

$repoRoot = (git rev-parse --show-toplevel)
if ($LASTEXITCODE -ne 0) { throw 'Exécuter depuis le dépôt EduPilot.' }
$repoRoot = [IO.Path]::GetFullPath($repoRoot.Trim()).TrimEnd('\', '/')
$secretDir = [IO.Path]::GetFullPath(
    (Join-Path $env:LOCALAPPDATA 'EduPilot\secrets\p37-design-hmac'))
if ($secretDir.Equals($repoRoot, [StringComparison]::OrdinalIgnoreCase) -or
    $secretDir.StartsWith($repoRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Le répertoire de secrets doit être extérieur au dépôt.'
}

New-Item -ItemType Directory -Path $secretDir -Force | Out-Null

# ACL du dossier : utilisateur courant et SYSTEM, héritées par le fichier créé.
$sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
$systemSid = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
$acl = [Security.AccessControl.DirectorySecurity]::new()
$acl.SetOwner($sid)
$acl.SetAccessRuleProtection($true, $false)
$inherit = [Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit'
foreach ($principal in @($sid, $systemSid)) {
    $rule = [Security.AccessControl.FileSystemAccessRule]::new(
        $principal, [Security.AccessControl.FileSystemRights]::FullControl,
        $inherit, [Security.AccessControl.PropagationFlags]::None,
        [Security.AccessControl.AccessControlType]::Allow)
    $acl.AddAccessRule($rule)
}
Set-Acl -LiteralPath $secretDir -AclObject $acl

$keyFile = Join-Path $secretDir 'edupilot.robot.deterministic-preview.integrity-key'
if (Test-Path -LiteralPath $keyFile) {
    if (-not (Test-Path -LiteralPath $keyFile -PathType Leaf)) {
        throw 'Le chemin de clé existant ne désigne pas un fichier.'
    }
    Write-Host 'Clé existante conservée, sans lecture ni régénération.'
} else {
    $stream = $null
    $rng = $null
    $randomBytes = New-Object byte[] 32
    $encodedBytes = $null
    try {
        $stream = [IO.File]::Open($keyFile, [IO.FileMode]::CreateNew,
            [IO.FileAccess]::Write, [IO.FileShare]::None)
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        $rng.GetBytes($randomBytes)
        # 256 bits d’entropie, représentés en texte Base64 ASCII, sans BOM ni newline.
        # Le HMAC utilise les octets UTF-8 de ce texte, sans décodage Base64.
        $encodedBytes = [Text.Encoding]::UTF8.GetBytes(
            [Convert]::ToBase64String($randomBytes))
        $stream.Write($encodedBytes, 0, $encodedBytes.Length)
        $stream.Flush()
    } finally {
        if ($stream) { $stream.Dispose() }
        if ($rng) { $rng.Dispose() }
        [Array]::Clear($randomBytes, 0, $randomBytes.Length)
        if ($encodedBytes) { [Array]::Clear($encodedBytes, 0, $encodedBytes.Length) }
    }
    Write-Host 'Clé persistante provisionnée ; aucune valeur affichée.'
}

# Seul le CHEMIN est exporté, jamais le contenu du secret.
$env:P37_DESIGN_HMAC_DIRECTORY = $secretDir.Replace('\', '/')
# Facultatif : mémoriser le chemin pour les prochaines sessions utilisateur Windows.
[Environment]::SetEnvironmentVariable(
    'P37_DESIGN_HMAC_DIRECTORY', $env:P37_DESIGN_HMAC_DIRECTORY, 'User')
```

En cas d’échec pendant l’écriture, ne pas supprimer ni régénérer automatiquement le fichier : examiner l’incident. Une clé déjà utilisée doit être restaurée depuis sa sauvegarde, jamais remplacée pour faire disparaître une erreur de vérification. Sauvegarder le fichier avec une solution chiffrée approuvée et les mêmes restrictions d’accès ; ne pas le copier dans le dépôt, une archive d’image ou un journal.

Le `.gitignore` bloque aussi les copies accidentelles du répertoire `p37-design-hmac` et des deux noms de fichiers secrets, à toute profondeur. Cette protection n’empêche pas `git add -f` ni une copie renommée : le stockage hors dépôt reste la règle principale.

## Vérification locale avant déploiement

Ces commandes ne démarrent aucun service et n’affichent aucun secret :

```powershell
if (-not $env:P37_DESIGN_HMAC_DIRECTORY) { throw 'Chemin HMAC non configuré.' }
$keyFile = Join-Path $env:P37_DESIGN_HMAC_DIRECTORY `
    'edupilot.robot.deterministic-preview.integrity-key'
if (-not (Test-Path -LiteralPath $keyFile -PathType Leaf)) {
    throw 'Fichier de clé absent : ne pas déployer.'
}
git check-ignore --no-index -- `
    'integration/accidental-copy/edupilot.robot.deterministic-preview.integrity-key' `
    'integration/accidental-copy/edupilot.robot.deterministic-preview.integrity-previous-keys'
```

Après accord, une validation native Compose peut être réalisée manuellement avec `config --quiet` : ne pas afficher la configuration complète, car elle contient les autres secrets interpolés. Aucune commande Docker Compose, y compris `config`, n’a été exécutée pendant cette préparation.

Le démarrage/recréation de `ai` nécessite un accord distinct. Flyway reste activé au démarrage : vérifier préalablement l’état des migrations et les autorisations correspondantes. Aucun changement de migration n’est inclus ici. Aucun rebuild d’image n’est nécessaire pour ce seul changement de configuration, si l’image actuellement utilisée contient déjà le code corrigé.

## Vérification fonctionnelle après déploiement autorisé

Conserver les variables PowerShell entre les étapes. Les POST ci-dessous créent des données de test : les exécuter uniquement dans le projet P3.7 autorisé. Le secret HMAC ne doit jamais être lu ni envoyé par le client.

```powershell
$api = 'http://localhost:18083/api/test-projects'
$projectId = '00000000-0000-0000-0000-000000000001'
$scope = "$api/$projectId"
$eligibility = Invoke-RestMethod "$scope/robot-catalog/design-eligibility"
if (-not $eligibility.eligible -or $eligibility.status -ne 'DESIGN_READY') {
    throw 'Catalogue logique non admissible.'
}
$body = @{
    name = 'P37 - contrôle HMAC persistant'
    businessDescription = 'Conception logique sans Runner'
    steps = @(@{ capability = 'SHELL_VERIFICATION'; parameters = @{} })
} | ConvertTo-Json -Depth 8
$p37Preview = Invoke-RestMethod -Method Post -Uri "$scope/deterministic-previews" `
    -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($body))
if ($p37Preview.generationMode -ne 'DETERMINISTIC') { throw 'Mode inattendu.' }
```

Contrôler ensuite uniquement les métadonnées de preuve avec cette requête SQL en lecture seule. La commande cible le conteneur PostgreSQL P3.7 existant et n’affiche ni clé ni MAC :

```powershell
@'
BEGIN READ ONLY;
SELECT evidence->>'schemaVersion' AS schema_version,
       evidence->>'integrityKeyId' AS key_id,
       evidence->>'generationMode' AS generation_mode,
       jsonb_typeof(evidence->'logicalCatalog') = 'object' AS has_logical_snapshot
FROM edupilot_test.test_robot_plan_preview
WHERE id = :'preview_id'::uuid;
COMMIT;
'@ | docker exec -i edupilot-p37-postgres-1 psql -X --set ON_ERROR_STOP=1 `
    --username edupilot_it --dbname edupilot_it --set "preview_id=$($p37Preview.previewId)"
```

Attendu : une ligne, `schema_version=2`, `key_id=p37-design-hmac-v1`, mode `DETERMINISTIC`, snapshot présent. Cette lecture contrôle le format ; elle ne vérifie pas le HMAC.

Faire ensuite recréer/redémarrer **manuellement, après accord**, uniquement le service P3.7 `ai`, avec le même montage et le même identifiant. Dans le délai de validité de la Preview (TTL inchangé), consommer la Preview créée avant ce redémarrage :

```powershell
$draftBody = @{
    previewId = $p37Preview.previewId
    businessName = 'P37 - contrôle HMAC persistant'
    businessDescription = 'Conception logique sans Runner'
} | ConvertTo-Json
$p37Draft = Invoke-RestMethod -Method Post -Uri "$scope/scenarios/from-deterministic-preview" `
    -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($draftBody))
if ($p37Draft.publicationStatus -ne 'DRAFT') { throw 'Statut inattendu.' }
$provenanceUrl = "$scope/scenarios/$($p37Draft.scenarioId)/versions/$($p37Draft.versionId)/provenance"
$provenance = Invoke-RestMethod $provenanceUrl
if ($provenance.kind -ne 'DETERMINISTIC' -or $provenance.generationMode -ne 'DETERMINISTIC') {
    throw 'Provenance inattendue.'
}
```

Le POST DRAFT et le GET provenance appellent les vérifications HMAC côté serveur. Leur succès est la preuve fonctionnelle de vérification, contrairement à la simple présence d’un hash en SQL. Après un second redémarrage autorisé, répéter le GET provenance ; une preuve consommée reste vérifiable après expiration de la Preview. Si la Preview non consommée a expiré avant le premier redémarrage, recommencer le test avec une nouvelle Preview sans changer son TTL.

Vérifier aussi qu’une nouvelle Preview peut être produite après redémarrage. Conserver les identifiants, statuts HTTP et heures de test, sans exporter les secrets. Les logs du sentinel doivent rester sans nouvel appel Runner/Ollama pendant le parcours logique. La préparation technique, la publication et l’exécution restent soumises aux protections existantes et à V4 ; cette procédure ne les lance pas.

## Rotation préservée

Le codec existant accepte toujours les anciennes clés via la propriété `edupilot.robot.deterministic-preview.integrity-previous-keys`. Un fichier facultatif portant exactement ce nom peut être placé dans le même répertoire protégé et sera chargé par le même `configtree:`. Son contenu suit le format existant : `ancien-id=Base64URL(octets de l’ancienne clé)`, avec plusieurs entrées séparées par des virgules.

Attention : pour la clé active provisionnée ici, ces octets sont ceux du **texte Base64 UTF-8 stocké dans le fichier**, pas les 32 octets aléatoires qui avaient servi à produire ce texte. Ne pas réutiliser le même identifiant pour des octets différents. Une rotation planifiée change l’identifiant actif dans l’override P3.7, conserve l’ancienne clé dans le trousseau de vérification et maintient ses sauvegardes aussi longtemps que les preuves correspondantes doivent être vérifiables. Aucune rotation automatique ni réauthentification silencieuse des preuves n’est ajoutée.

## Vérifications de cette préparation

- Analyse YAML des deux fichiers Compose, avec prise en charge des tags `!override`/`!reset` : PASS.
- Validation locale contre le schéma JSON officiel Compose (JSON Schema 2020-12) : PASS pour les deux fichiers. Le fichier historique est uniquement lu, inchangé.
- Assertions : import obligatoire, identifiant stable, bind en lecture seule, répertoire externe requis, absence de clé HMAC dans les variables du conteneur, sentinel conservé : PASS.
- Contrôle Git des chemins secrets et `git diff --check` : PASS.
- Aucun secret créé/lu ; aucune commande Compose, aucun service démarré ; aucune modification Java, Flyway ou PostgreSQL.
- Limites : la validation de schéma ne remplace pas la fusion/interpolation native de Compose, les ACL Windows/Docker Desktop, la résolution Spring effective ni le parcours après redémarrage. Ces contrôles restent à exécuter sur Windows après les accords nécessaires.

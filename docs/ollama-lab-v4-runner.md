# Ollama Lab — préparation du Runner V4 (étape 33)

## État et périmètre

Overlay préparé, **aucun démarrage ni appel de certification effectué**. Les
commandes ci-dessous sont réservées à une exécution future après autorisation
humaine explicite. Aucun fichier applicatif, migration, secret existant ou fichier
P3.7 n'est modifié. Aucune donnée ni configuration de conteneur existant n'est
modifiée par cette préparation.

Le résultat actuellement observé par l'opérateur est
`CATALOG_CERTIFICATION_MISSING` pour le projet
`00000000-0000-0000-0000-000000000001`. Cela justifie le bootstrap V4 ; cela ne
prouve pas encore la compatibilité physique de l'image et des ressources.

## Architecture V4 réutilisée

| Étape | Composants existants et contrôles |
|---|---|
| Admission du bootstrap | `LocalDemoCatalogPreparationController`, `POST /api/test-projects/{projectId}/robot-catalog/prepare-local`, uniquement profil `local` et propriété `edupilot.local.catalog-preparation.enabled=true`. Le service rejette les profils autres que local/test et tout projet différent du projet de démonstration configuré. |
| Autorisation | `LocalProjectWebSecurity` / `LocalProjectPermissionService` / `ProjectAuthorizationService` : `PROJECT_ACCESS` sur le projet résolu côté serveur, selon le mécanisme V17 activé dans le Lab. `CREATE_DRAFT` reste destiné à la suite des tests IA. Aucune nouvelle permission n'est nécessaire pour cet endpoint de bootstrap. |
| Jeton administratif | **Exception existante à connaître** : `AdminMutationFilter` exempte exactement ce POST lorsque la préparation locale est activée dans les profils autorisés. Un en-tête administratif n'ajoute donc pas de protection effective à cet endpoint. Les autres routes administratives gardent leurs contrôles. Aucun changement de filtre n'est livré. |
| Orchestration | `LocalDemoCatalogPreparationService` charge le catalogue, vérifie la validation logique, retourne `READY` si déjà admissible, sinon valide la version courante, certifie, applique les preuves physiques, active, puis recharge via `ProjectRobotCatalogService.loadRequiredForGeneration`. Il ne crée ni keyword ni ressource manquante. |
| Manifeste | `RobotCatalogManifestFactory` produit les chemins des ressources actives associées au projet et les noms/signatures des keywords actifs. `RobotCatalogCertificationService` fixe version et nonce aléatoire. |
| Appel Runner | `RunnerCertificationClient` appelle `POST http://robot-runner:8090/api/resource-certifications`, avec `X-Runner-Token`, le projet, la version, le nonce et le manifeste. Aucun appel direct du navigateur au Runner. |
| Vérification physique | `ResourceCertificationController` → `ResourceCertificationService` → `ResourceVerificationService` → `DockerResourceVerifier`. Le Runner lance l'image épinglée par digest et son `/opt/edupilot/verify_robot_resources.py`. |
| Contrôle des ressources | Le script parse les ressources Robot sans exécuter les keywords ni importer Browser : chemins relatifs sûrs, refus des liens symboliques, imports transitifs, cycles, quotas, bibliothèque autorisée `Browser`, noms et arguments de keywords, SHA-256 des octets réellement lus. Ce contrôle physique n'est pas un test navigateur. |
| Signature | Le Runner ne signe qu'un rapport valide. Clé privée Ed25519 **PKCS#8 DER** du Lab ; JSON canonique trié, dates, identité Runner, digest image, hash du manifeste, nonce, ressources, keywords et expiration inclus. Signature Base64, clé identifiée par `ollama-lab-ed25519-v1`. |
| Vérification backend | `CertificationVerifier` utilise la clé publique **X.509 DER** du Lab, vérifie Ed25519, projet/version/nonce, Runner/digest/key ID, dates, hash et correspondance exacte avec le manifeste. La simple déclaration d'un digest n'atteste pas la présence locale de l'image. |
| Persistance et preuves | `RobotCatalogCertificationService` verrouille/revérifie version et manifeste avant insertion dans `edupilot_test.test_project_robot_resource_certification` (V4), unicité nonce/hash contre le rejeu. `RobotCatalogPhysicalProofService` revérifie l'attestation courante puis renseigne `robot_resource.sha256` et `physical_verified_at` (V3). |
| Activation | `ProjectRobotCatalogAdminService.activate` et `CertifiedCatalogEligibilityService` gardent les contrôles de configuration validée/active, version courante, preuves physiques et attestation signée non expirée. L'API d'admissibilité doit ensuite retourner `eligible=true`, `status=ELIGIBLE`. |

L'orchestration complète n'est **pas une transaction unique** : validation,
certification, promotion des preuves et activation ont leurs propres contrôles et
transactions. Un échec peut laisser des étapes valides persistées ; ne pas réparer
par SQL ni fabriquer une ligne READY. Examiner `status`, `blockedCode` et
`blockedMessage`, corriger la cause puis seulement décider d'une nouvelle tentative.

La génération IA et la création DRAFT vérifient les preuves persistées via le
catalogue de génération ; elles n'ont pas besoin de contacter le Runner. Elles ne
contournent ni V4, ni D6, ni V11.

## Configuration livrée

`docker-compose.ollama-lab.runner.yml` s'utilise **uniquement** avec le Compose Lab
principal et le nom de projet exact `edupilot-ollama-lab`.

- Service `robot-runner`, hostname et identité `edupilot-ollama-lab-runner`, image
  existante `edu-pilot-robot-runner-service:it`, sans build/pull automatique,
  sans port publié, redémarrage automatique désactivé.
- Unique réseau attaché : `edupilot-ollama-lab_lab`. Le vérificateur éphémère
  utilise `--network none` selon le code existant.
- Volumes Compose implicites : `edupilot-ollama-lab_runner_resources`,
  `edupilot-ollama-lab_runner_results`, et **le seul volume de suites du Lab**
  `edupilot-ollama-lab_suites`, aussi monté par le backend.
- Sources `EduPilot-web/e2e/resources` et `EduPilot-web/e2e/tests` en lecture seule.
  L'entrypoint copie seulement les fichiers absents vers les volumes de travail.
  Il ne met pas à jour les fichiers déjà présents. Ne pas effacer ces volumes pour
  forcer un résultat ; diagnostiquer toute divergence de ressources avant reprise.
- Clé privée existante
  `.edupilot-secrets/ollama-lab/integration/runner-ed25519-private.der`, secret
  Compose en lecture seule, mode demandé `0400`. Sous Docker Desktop les modes
  des secrets basés sur fichiers ne sont pas toujours appliqués : les ACL hôtes
  restent nécessaires. Le backend conserve uniquement la clé publique existante.
- Image de vérification :
  `edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f`.
  Le tag `18.9.1` seul ne suffit pas : cette référence **par digest** doit être
  disponible dans le daemon utilisé par le Runner.
- Override backend temporaire : bootstrap activé sur le seul projet démonstrateur,
  Runner URL interne, jeton dédié, délai de lecture 90 s (vérification physique
  limitée à 60 s + marge). Identité, permissions, clés de confiance, datasource,
  Ollama et frontend restent inchangés. Le service Runner est attendu démarré par
  Compose, mais `service_started` ne garantit pas la disponibilité HTTP Java.
- `integration/ollama-lab.runner.env.example` contient uniquement un emplacement
  pour `LAB_RUNNER_TOKEN`. Un **nouveau jeton de transport propre au Lab**, distinct
  du jeton admin, doit être fourni par l'opérateur dans le fichier local ignoré
  `integration/.env.ollama-lab.runner`. Aucun secret existant n'est régénéré ;
  aucune clé P3.7 n'est copiée. Ne pas utiliser le placeholder de l'exemple.

**Durée de validité : 15 minutes**, valeur par défaut existante conservée.
Après arrêt du Runner, les preuves restent en PostgreSQL, mais l'admissibilité
expire. Le parcours IA sans Runner fonctionne seulement pendant la validité de
l'attestation et tant que la configuration ne change pas. Une nouvelle fenêtre de
certification autorisée sera nécessaire après expiration ; une durée différente
nécessite une décision explicite, pas un assouplissement silencieux de V4.

## Ressources et prérequis à confirmer

Contrôle statique du dépôt : la migration V2 associe `common.robot` au projet de
démonstration et déclare :

| Contrat | Ressource locale |
|---|---|
| `Aller a la page EduPilot(path)` | Présent, argument `${path}` |
| `Verifier le shell EduPilot()` | Présent, aucun argument |
| `Verifier le titre de page(title)` | Présent, argument `${title}` |
| Setup `Ouvrir le navigateur()` | Présent |
| Teardown `Fermer le navigateur avec diagnostic()` | Présent |

`common.robot` n'importe que `Browser`, autorisé par le vérificateur. Le Dockerfile
`EduPilot-web/e2e/Dockerfile.robot` dérive de Browser `18.9.1` et installe le script
V4 en lecture/exécution. Aucun fichier nécessaire au contrat seed n'est identifié
comme manquant dans le dépôt. Le vérificateur physique doit encore confirmer ces
constats sur le volume réel et dans l'image exacte. Il n'exécute pas les assertions
sur le shell ni les routes de l'application.

La base Lab n'a pas été consultée : le profil, les associations actives, les
keywords/arguments et la version réelle peuvent différer du seed. Ils doivent être
logiquement valides avant certification. Aucun service `web` de démonstration n'est
nécessaire à la certification statique physique ; `test-web` est le concepteur de
tests, pas l'application cible d'une future exécution. `ROBOT_BASE_URL` de cet
overlay n'est pas une validation d'un environnement d'exécution.

Prérequis bloquants possibles : image épinglée non résoluble localement, ancienne
image Runner ne contenant pas les classes V4 auditées, clés DER mal formées ou non
appariées, droits de lecture du volume insuffisants pour UID 1000, catalogue réel
divergent, API Java non encore prête. La présence des images/digests annoncée par
l'opérateur ne remplace pas une certification. Aucune image n'a été reconstruite.

## Risques du socket et réduction de l'exposition

Le mécanisme actuel appelle la CLI Docker pour créer et nettoyer le conteneur de
vérification : **l'accès au daemon Docker est indispensable à cette implémentation**.
Monter le socket en `:ro` ne rend pas l'API Docker accessible en lecture seule.
L'overlay expose donc explicitement `/var/run/docker.sock` en lecture/écriture,
uniquement au Runner temporaire, comme l'exige le chemin existant.

Ce privilège permet à un processus compromis de piloter le daemon : accès ou
modification des autres conteneurs (y compris P3.7), lecture de leurs secrets,
montages hôtes, création de conteneurs privilégiés. Sous Docker Desktop, cela
concerne le daemon/VM et les fichiers hôtes accessibles à Docker. **L'isolation du
réseau et des volumes ne protège pas P3.7 contre un Runner compromis utilisant ce
socket.** `no-new-privileges` ne bloque pas cette capacité non plus.

Mesures retenues : aucun port Runner publié, jeton API dédié, clé privée Lab seule,
images existantes avec vérificateur épinglé, seeds RO, aucun restart automatique,
fenêtre courte et arrêt dès la fin. Le conteneur vérificateur existant est non-root,
sans réseau, filesystem RO, ressources RO, capabilities retirées, limites CPU/mémoire/
PID et tmpfs limité. Ces protections concernent l'enfant, pas l'API Docker du parent.

La solution la moins privilégiée sans changer V4 est un **daemon/VM Docker dédié au
Lab**, avec les mêmes images et volumes mais sans ressources P3.7 accessibles. Elle
reste une option opérateur avant exécution ; elle n'est pas mise en place ici. Un
proxy socket autorisant simplement `containers/create` ne garantit pas l'isolement
sans restriction des images/montages/commandes. Aucune fausse protection de ce type
n'est ajoutée. Si le socket partagé est conservé, son risque doit être accepté
explicitement avant démarrage.

Le bootstrap local possède une exemption de jeton admin préexistante : durant son
activation, un client pouvant atteindre l'API avec l'identité locale simulée peut
le déclencher sur le projet seed. Limiter l'accès au poste, fermer l'UI durant
l'opération, garder l'activation très brève. L'identité simulée partagée n'est pas
un contrôle d'identité utilisateur de production. Ne jamais activer cet overlay
en recette/production ni publier son API hors loopback.

## Procédure future — Windows PowerShell 5.1

**Ne pas exécuter avant validation humaine.** Aucun Runner n'a été démarré par
l'agent. Les commandes sont compatibles avec Windows PowerShell 5.1 ; elles n'ont
pas été exécutées dans PowerShell ici. Elles ne démarrent ni test Robot ni génération
IA, mais le POST de bootstrap exécutera le vérificateur physique dans Docker et
écrira les preuves dans la seule base Lab.

### 1. Précontrôles et paramètres

Depuis `D:\dev\IA\EduPilot-project`, conserver les secrets déjà préparés.
Après accord sur un jeton API Runner distinct, copier l'exemple **uniquement si le
fichier cible n'existe pas**, puis renseigner ce seul nouveau jeton dans un éditeur
privé. Ne pas modifier `integration/.env.ollama-lab`.

```powershell
Set-Location 'D:\dev\IA\EduPilot-project'
if (-not (Test-Path 'integration/.env.ollama-lab.runner')) {
  Copy-Item 'integration/ollama-lab.runner.env.example' 'integration/.env.ollama-lab.runner'
}
# Renseigner LAB_RUNNER_TOKEN hors de l'historique de commandes avant la suite.
$lab = @('-p', 'edupilot-ollama-lab', '--env-file', 'integration/.env.ollama-lab',
  '-f', 'docker-compose.ollama-lab.yml')
$bootstrap = @('-p', 'edupilot-ollama-lab', '--env-file', 'integration/.env.ollama-lab',
  '--env-file', 'integration/.env.ollama-lab.runner',
  '-f', 'docker-compose.ollama-lab.yml', '-f', 'docker-compose.ollama-lab.runner.yml')

# Ne jamais afficher le rendu complet de config avec les vrais fichiers env.
docker compose @bootstrap config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration bootstrap invalide.' }
$raw = & docker compose @bootstrap config --format json
if ($LASTEXITCODE -ne 0) { throw 'Lecture configuration impossible.' }
$cfg = ($raw -join "`n") | ConvertFrom-Json
Remove-Variable raw
if ($cfg.name -ne 'edupilot-ollama-lab') { throw 'Mauvais projet Compose.' }
$settings = $cfg.services.ai.environment
$token = [string]$settings.ROBOT_RUNNER_TOKEN
if ([string]::IsNullOrWhiteSpace($token) -or $token.StartsWith('REPLACE_WITH_')) {
  throw 'Jeton Runner Lab non renseigne.'
}
if ($token -eq $settings.EDUPILOT_ADMIN_TOKEN) { throw 'Utiliser un jeton Runner distinct.' }
foreach ($key in @('SPRING_DATASOURCE_PASSWORD', 'EDUPILOT_ADMIN_TOKEN', 'DETERMINISTIC_PREVIEW_INTEGRITY_KEY')) {
  $value = [string]$settings.$key
  if ([string]::IsNullOrWhiteSpace($value) -or $value.StartsWith('REPLACE_WITH_')) {
    throw "Secret Lab non renseigne : $key"
  }
}
foreach ($path in @('.edupilot-secrets/ollama-lab/integration/runner-ed25519-private.der',
    '.edupilot-secrets/ollama-lab/runner-ed25519-public.der')) {
  if (-not (Test-Path -PathType Leaf $path)) { throw 'Cle Lab manquante.' }
}
# Ne pas afficher $cfg, $settings ou les jetons. Pas de transcript partage.
$adminHeaders = @{ 'X-EduPilot-Admin-Token' = [string]$settings.EDUPILOT_ADMIN_TOKEN }
Remove-Variable token, value, settings, cfg

# Le reseau doit deja appartenir au seul projet Lab.
$owner = & docker network inspect --format '{{index .Labels "com.docker.compose.project"}}' edupilot-ollama-lab_lab
if ($LASTEXITCODE -ne 0 -or $owner -ne 'edupilot-ollama-lab') { throw 'Reseau Lab absent ou inattendu.' }
foreach ($image in @('edu-pilot-robot-runner-service:it',
    'edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f')) {
  docker image inspect --format '{{.Id}}' $image
  if ($LASTEXITCODE -ne 0) { throw 'Image locale requise absente. Ne pas tirer une image arbitraire.' }
}
```

Ne pas changer `-p` : les noms de volumes passés à la CLI Docker par le Runner
correspondent exactement à ce projet Compose. Le Runner n'ajoute aucun port hôte ;
les ports 14302 et 18084 appartiennent déjà au Lab. Ne pas utiliser les anciens
précontrôles exigeant ces deux ports libres pendant que le Lab tourne normalement.
Vérifier avant exécution les clés Ed25519 appariées avec un outil local de confiance,
sans afficher leur contenu ni les régénérer. En cas de doute, arrêter la procédure.

### 2. Démarrage temporaire (après autorisation explicite)

```powershell
docker compose @bootstrap up -d --no-deps --no-build --pull never robot-runner
if ($LASTEXITCODE -ne 0) { throw 'Demarrage Runner Lab echoue.' }
# Lire uniquement les logs de demarrage, sans dump env ni mode debug HTTP.
docker compose @bootstrap logs --tail 40 robot-runner
# Attendre le message Java de demarrage reussi avant de continuer.
# Reconfiguration explicite du seul backend Lab, PostgreSQL et frontend preserves.
docker compose @bootstrap up -d --no-deps --no-build --pull never ai
if ($LASTEXITCODE -ne 0) { throw 'Configuration backend Lab echouee.' }
docker compose @bootstrap logs --tail 40 ai
# Attendre egalement la disponibilite du backend. Ne pas boucler sur le POST.
```

Le Runner peut accepter d'autres routes dans son image, mais aucune exécution,
publication ou nouvelle permission n'est ajoutée par cet overlay. Ne pas utiliser
les boutons de préparation/publication/exécution pendant ce bootstrap.

### 3. Certification physique et contrôle final

```powershell
$base = 'http://127.0.0.1:18084/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog'
# Endpoint a effets persistants : un seul appel intentionnel.
try {
  $result = Invoke-RestMethod -Method Post -Uri ($base + '/prepare-local') -Headers $adminHeaders -TimeoutSec 180
  $result | Select-Object projectId, configurationVersion, status, alreadyReady, blockedCode, blockedMessage
  if ($result.status -ne 'READY') { throw 'Preparation bloquee : examiner les motifs avant toute nouvelle tentative.' }
  $eligibility = Invoke-RestMethod -Method Get -Uri ($base + '/eligibility') -TimeoutSec 30
  $eligibility | Select-Object projectId, configurationVersion, eligible, status, message
  if (-not $eligibility.eligible -or $eligibility.status -ne 'ELIGIBLE') { throw 'Catalogue non admissible.' }
} finally {
  Remove-Variable adminHeaders -ErrorAction SilentlyContinue
}
```

Le GET d’admissibilité retourne HTTP 409 lorsque le catalogue est bloqué, avec
le statut métier dans le corps ; PowerShell lève alors une erreur HTTP.
Un HTTP 200 seul ne signifie pas certification réussie : `status=BLOCKED` reste un
échec. Exemples à traiter séparément : `PROJECT_PERMISSION_DENIED` (403, V17),
`RUNNER_AUTHENTICATION_REFUSED`, `RUNNER_UNAVAILABLE`/`RUNNER_TIMEOUT`,
`RUNNER_REPORT_INVALID` (ressource ou contrat), `ATTESTATION_INVALID` (signature,
clé, digest, horloge ou manifeste), `CERTIFICATION_PERSISTENCE_FAILED`, conflit de
version. Ne pas remplacer une preuve, désactiver une vérification, ni importer une
attestation P3.7. Pas de nouvelle tentative automatique sur erreur/timeout : vérifier
l'état persistant d'abord.

### 4. Retour immédiat au mode normal (également après échec)

```powershell
# Le backend revient au fichier de base : bootstrap=false, Runner URL loopback:9,
# jeton Runner vide, permissions PROJECT_ACCESS,CREATE_DRAFT inchangees.
docker compose @lab up -d --no-deps --no-build --pull never ai
if ($LASTEXITCODE -ne 0) {
  # Couper au moins l'acces au socket ; la restauration backend reste a traiter.
  docker compose @bootstrap stop robot-runner
  throw 'Restauration backend echouee : Runner arrete, intervention requise.'
}
docker compose @bootstrap stop robot-runner
if ($LASTEXITCODE -ne 0) { throw 'Arret Runner echoue : intervention requise.' }
docker compose @bootstrap rm -f robot-runner
if ($LASTEXITCODE -ne 0) { throw 'Suppression du conteneur Runner arrete echouee.' }
docker compose @lab config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration normale invalide.' }
# Apres retour de Java, controle non destructif ; peut refuser si TTL expire.
Invoke-RestMethod -Method Get -Uri ($base + '/eligibility') -TimeoutSec 30 |
  Select-Object projectId, configurationVersion, eligible, status, message
```

Ne pas exécuter `down -v`, `volume rm` ou `prune`. Les volumes Lab, le catalogue,
les preuves et attestations persistent. Conserver la clé publique et les identités/
digest de confiance dans le Compose principal. Le fichier privé et le jeton Runner
restent protégés hors Git, non montés/injectés en mode normal. Aucune permission
temporaire n'a été ajoutée, donc aucune ligne de permissions à supprimer. Vérifier
sur l'instance restaurée que `prepare-local` n'est plus exposé (avec le jeton admin
valide, 404 attendu ; sans jeton, le filtre peut répondre 401), que le
Runner ne tourne plus et que le statut est `ELIGIBLE` avant expiration.

## Vérifications réalisées et limites

Commandes statiques, utilisant **uniquement les exemples publics**, sans daemon
muté, Runner, Robot, Ollama ni base de données :

```text
python3 integration/test_ollama_lab_config.py
python3 integration/test_ollama_lab_runner_config.py
docker compose -p edupilot-ollama-lab --env-file integration/ollama-lab.env.example --env-file integration/ollama-lab.runner.env.example -f docker-compose.ollama-lab.yml -f docker-compose.ollama-lab.runner.yml config --quiet
git diff --check
```

Résultats : **15/15** tests du mode normal, **12/12** tests de l'overlay ; rendu
Compose fusionné réussi. Le contrôle whitespace des cinq fichiers Lab est réussi ;
`git diff --check` global signale une ligne vide finale préexistante dans
`docker-compose.p37.e2e.yml`, laissé inchangé conformément au périmètre autorisé. Les tests couvrent indépendance des
réseaux/volumes/secrets, montages seed RO, clé privée réservée au Runner, cohérence
identités/digest/jetons, refus sans jeton Runner, absence de port Runner, périmètre
des overrides backend, contrats seed et maintien du bootstrap désactivé dans la base.
Les 15 tests préexistants comportent aussi une vérification de bind temporaire des
ports dans l'espace hôte de l'agent ; elle ne certifie pas les ports Windows.

Ces résultats **ne certifient pas** les ressources, les clés, les images réellement
chargées, la base actuelle, la génération IA ni les scripts sous PowerShell 5.1.
Les tests Java/Angular ne sont pas relancés : aucun code applicatif ne change.
Aucune lecture du contenu des vrais fichiers de secrets/clefs n'a été nécessaire.

Décisions/prérequis avant la suite : autorisation humaine de démarrer le Runner et
de modifier temporairement **le seul backend Lab**, acceptation du risque du daemon
partagé ou choix d'un daemon dédié, fourniture privée du jeton Runner distinct,
confirmation des images et clés. Après certification, vérifier Angular → Ollama
`gemma2:2b` → preview persistée → DRAFT dans la fenêtre de validité. L'exécution
Robot et les rapports restent une phase distincte.

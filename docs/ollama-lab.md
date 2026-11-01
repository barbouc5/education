# Laboratoire Ollama indépendant

## État livré

Le laboratoire est défini par `docker-compose.ollama-lab.yml`, sans inclusion des
fichiers integration/P3.7. Projet Compose : **edupilot-ollama-lab**.
Aucun conteneur, appel Ollama ou test Robot n'a été lancé pour cette intervention.
Aucune base existante n'a été consultée ou modifiée. Les applications et migrations
sont inchangées ; les migrations existantes seront appliquées par Flyway uniquement
à la base du laboratoire au premier démarrage autorisé.

Fichiers ajoutés :

- `docker-compose.ollama-lab.yml` : trois services autonomes.
- `integration/ollama-lab.env.example` : paramètres d'exemple sans secrets réels.
- `integration/test_ollama_lab_config.py` : 15 vérifications statiques automatisées.
- `docs/ollama-lab.md` : ce guide.

## Architecture et isolation

| Service | Configuration |
|---|---|
| `postgres` | `postgres:15-alpine`, base `edupilot_ollama_lab`, utilisateur `edupilot_lab`, aucun port hôte |
| `ai` | Image locale existante, profil `local`, port `127.0.0.1:18084`, datasource exclusivement vers le PostgreSQL du laboratoire |
| `test-web` | Image locale existante, port `127.0.0.1:14302`, proxy Nginx existant vers `ai:8082` |

Ollama reste extérieur à Compose :
`http://host.docker.internal:11434/api/generate`, modèle **gemma2:2b**.
L'alias host-gateway est explicite. La connectivité réelle sous Docker Desktop ou
Linux reste à vérifier ultérieurement ; aucun changement du bind Ollama ou du
pare-feu n'est effectué.

Les ressources Compose sont automatiquement préfixées par le nom du projet :
`edupilot-ollama-lab_postgres_data`, `edupilot-ollama-lab_suites` et
`edupilot-ollama-lab_lab` pour le réseau. Aucun `external`, `container_name`,
montage hôte de données, réseau P3.7 ou volume P3.7. Les images sont partagées comme
artefacts immuables ; leurs conteneurs et données ne le sont pas.

Le seul fichier hôte monté est une **clé publique propre au laboratoire** :
`.edupilot-secrets/ollama-lab/runner-ed25519-public.der`. Aucun montage de clé privée,
de preuves P3.7 ou de socket Docker. Le répertoire `.edupilot-secrets/` est déjà
ignoré par Git ; le fichier réel `integration/.env.ollama-lab` l'est également.

Les images n'ont pas de section build, et `pull_policy: never` empêche tout
téléchargement implicite. Le laboratoire n'implique aucune reconstruction d'image.
Ne pas fusionner ce Compose avec les fichiers P3.7 ni utiliser `-p edupilot-p37`.

## Identité, secrets et protections

Identité simulée propre au laboratoire :
`00000000-0000-0000-0000-0000000000a2`.
Le projet de démonstration créé par les migrations garde son UUID
`00000000-0000-0000-0000-000000000001`, mais il s'agit d'une ligne indépendante dans
une autre base. L'égalité d'UUID ne partage aucune donnée ou permission avec P3.7.

Le plafond de permissions est volontairement **PROJECT_ACCESS,CREATE_DRAFT**,
avec attribution persistante V17 aux projets créés par cette identité locale.
Les opérations de validation métier, préparation, publication et exécution ne sont
pas ajoutées au plafond de cette phase. Leur validation future nécessitera une
configuration explicitement approuvée ; les contrôles applicatifs restent intacts.
Le jeton administratif reste obligatoire pour les mutations administratives.

À fournir par l'opérateur, sans réutiliser les secrets P3.7 :

- `LAB_POSTGRES_PASSWORD` : nouveau mot de passe de la base indépendante.
- `LAB_ADMIN_TOKEN` : nouveau jeton administratif du laboratoire.
- `LAB_DESIGN_INTEGRITY_KEY` : clé HMAC persistante propre au laboratoire, aléatoire,
  au moins 32 caractères ASCII, conservée entre redémarrages. Identifiant dédié
  `ollama-lab-design-hmac-v1` ; aucune clé antérieure importée.
- Une paire Ed25519 dédiée au futur bootstrap V4 ; seule sa clé publique DER X.509
  est montée par le Compose actuel. La clé privée reste hors des services livrés.

Aucun secret ni paire de clés n'a été généré pendant cette intervention. Les valeurs
`REPLACE_WITH_...` de l'exemple ne sont pas utilisables pour démarrer le laboratoire.
Les secrets d'environnement restent visibles à un administrateur Docker : protéger
les ACL du fichier local et ne pas publier un rendu complet de `compose config`.
La capture des prompts est vide/désactivée et le RAG est désactivé par défaut.

Le Runner n'est pas déployé. `ROBOT_RUNNER_URL=http://127.0.0.1:9` cible une
adresse locale inaccessible dans le conteneur `ai`, sans contact avec le Runner
P3.7. Le bootstrap local du catalogue est désactivé. Aucune certification n'est
inventée ; V4, D6, V11, les dépendances et les permissions ne sont pas contournés.

## Prérequis et compatibilité des images

Les valeurs proposées sont `edupilot-p37-ai:local` et
`edupilot-p37-test-web:local`, les noms documentés dans le Compose P3.7. Elles sont
configurables via `LAB_AI_IMAGE` et `LAB_TEST_WEB_IMAGE` pour choisir les images
locales validées, idéalement identifiées par leur digest.

**Ces deux tags sont absents du Docker accessible à l'agent.** D'autres images
applicatives sont présentes, mais elles n'ont pas été substituées arbitrairement.
La compatibilité binaire des images réellement choisies reste donc à confirmer.
L'image IA doit contenir les migrations jusqu'à V19 et les services audités ;
l'image Angular doit contenir le proxy `/api/...` → `http://ai:8082` et l'UI attendue.
Les Dockerfiles et le Nginx du dépôt sont compatibles avec cette topologie.

Le PostgreSQL 15 est déjà présent dans le cache Docker inspecté ; vérifier aussi
sa disponibilité sur le poste opérateur. Aucun pull n'a été exécuté.
La présence du modèle `gemma2:2b` et la joignabilité Ollama ne sont pas établies.

Les ports 14302 et 18084 ne sont utilisés par aucun port littéral des autres
Compose versionnés. Leur bind temporaire est possible dans l'environnement Linux
de vérification. Cela ne garantit pas leur disponibilité Windows/Docker Desktop :
le précontrôle PowerShell ci-dessous doit être exécuté sur le poste concerné.

## Préparation locale — sans démarrage

Depuis la racine du dépôt, après fourniture des nouveaux secrets et clés par
l'opérateur. Ne pas écraser un fichier d'environnement déjà préparé :

```powershell
if (-not (Test-Path 'integration/.env.ollama-lab')) {
  Copy-Item 'integration/ollama-lab.env.example' 'integration/.env.ollama-lab'
}
```

Renseigner ce fichier dans un éditeur privé et préparer la clé publique dédiée au
chemin indiqué. Ne copier ni `.env.integration`, ni les clés/secrets P3.7.
Un générateur existant est disponible dans
`integration/Generate-Test-CertificationKeys.ps1`, mais sa voie de secours peut
**démarrer un conteneur OpenSSL**. Ne pas le lancer dans la phase statique actuelle.
Une génération locale hors Docker ou une exécution future de cet outil dans un
répertoire dédié devra être choisie explicitement, sans écrasement de clés existantes.

Précontrôles PowerShell, sans démarrer de conteneur :

```powershell
$lab = @('-p', 'edupilot-ollama-lab',
  '--env-file', 'integration/.env.ollama-lab',
  '-f', 'docker-compose.ollama-lab.yml')

docker compose @lab config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration laboratoire invalide.' }

# Le JSON reste en mémoire : ne pas afficher $model ou les variables de secrets.
$rendered = & docker compose @lab config --format json
if ($LASTEXITCODE -ne 0) { throw 'Lecture de configuration impossible.' }
$model = ($rendered -join "`n") | ConvertFrom-Json
Remove-Variable rendered
if ($model.name -ne 'edupilot-ollama-lab') { throw 'Projet Compose inattendu.' }
$settings = $model.services.ai.environment
foreach ($key in @('SPRING_DATASOURCE_PASSWORD', 'EDUPILOT_ADMIN_TOKEN',
    'DETERMINISTIC_PREVIEW_INTEGRITY_KEY')) {
  $value = [string]$settings.$key
  if ([string]::IsNullOrWhiteSpace($value) -or $value.StartsWith('REPLACE_WITH_')) {
    throw "Secret laboratoire non renseigné : $key"
  }
}
if ([Text.Encoding]::UTF8.GetByteCount($settings.DETERMINISTIC_PREVIEW_INTEGRITY_KEY) -lt 32) {
  throw 'Clé HMAC laboratoire trop courte.'
}
if (-not (Test-Path -PathType Leaf '.edupilot-secrets/ollama-lab/runner-ed25519-public.der')) {
  throw 'Clé publique V4 propre au laboratoire absente.'
}
$listeners = @(Get-NetTCPConnection -State Listen -ErrorAction Stop |
  Where-Object { $_.LocalPort -in @(14302, 18084) })
if ($listeners.Count -gt 0) { throw 'Un port du laboratoire est déjà occupé.' }
foreach ($image in @($model.services.ai.image, $model.services.'test-web'.image,
    $model.services.postgres.image)) {
  docker image inspect --format '{{.Id}}' $image
  if ($LASTEXITCODE -ne 0) { throw "Image locale manquante : $image" }
}
Remove-Variable value, settings, model
```

La présence d'une clé publique ne suffit pas à prouver son format ou une
certification. Vérifier localement son format Ed25519 DER X.509 avec les outils de
clés, sans en imprimer de contenu. Le bootstrap V4 vérifiera la signature réelle.
Les variables `LAB_*` du shell peuvent surcharger le fichier : ne pas conserver de
valeurs inattendues dans la session PowerShell.

## Démarrage et arrêt futurs par l'opérateur

**Commandes non exécutées par l'agent.** Après précontrôles et autorisation de
l'opérateur, reprendre `$lab` défini ci-dessus :

```powershell
docker compose @lab up -d --no-build --pull never postgres ai test-web
if ($LASTEXITCODE -ne 0) { throw 'Démarrage du laboratoire échoué.' }
docker compose @lab ps
docker compose @lab logs --tail 100 ai
```

Vérifier PostgreSQL sain, démarrage Spring et Flyway jusqu'à V19, puis ouvrir
`http://127.0.0.1:14302`. Cette phase démarre uniquement le laboratoire ; elle
n'active ni catalogue, Runner, génération IA ni test Robot automatiquement.
La génération doit rester refusée si la certification V4 manque.

Arrêt avec conservation des données du laboratoire :

```powershell
docker compose @lab stop test-web ai postgres
if ($LASTEXITCODE -ne 0) { throw 'Arrêt du laboratoire échoué.' }
```

Ne pas utiliser `down -v`, de commande de prune ou les arguments Compose P3.7.
Ne pas perdre/changer les clés HMAC ou le mot de passe d'une base déjà initialisée.
Modifier `POSTGRES_PASSWORD` après initialisation ne met pas à jour le rôle SQL.

## Catalogue V4 — procédure proposée, exécution à valider séparément

Une base neuve reçoit le projet, les ressources/profils/keywords de démonstration
via les migrations. Cela **ne produit pas une certification physique admissible**.
`CertifiedCatalogEligibilityService` exige notamment version/activation cohérentes,
attestation non expirée, signature valide et preuves SHA-256 correspondant au manifeste.

Le mécanisme existant à réutiliser est :

`POST /api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/prepare-local`

Il appelle les services existants de validation logique, certification Runner,
promotion des preuves physiques et activation. `LocalDemoCatalogPreparationService`
vérifie ensuite `loadRequiredForGeneration` et doit retourner `status=READY`.
L'appel doit conserver le jeton administratif et l'autorisation PROJECT_ACCESS.
Ne pas l'appeler dans la configuration livrée : il est volontairement désactivé.

Étapes à préparer et approuver avant toute exécution :

1. Fournir la paire Ed25519 **laboratoire**. La clé publique montée doit correspondre
   à la future clé privée du Runner isolé, avec `keyId=ollama-lab-ed25519-v1`.
2. Préparer un overlay de bootstrap **laboratoire seulement**, non fourni par cette
   livraison : Runner dédié, identité `edupilot-ollama-lab-runner`, image Robot au
   digest attendu, nouveaux volumes de ressources/résultats du laboratoire et
   réseau `edupilot-ollama-lab_lab`. Aucun volume, clé, preuve ou réseau P3.7.
3. Reprendre les mécanismes existants de seed des ressources depuis le dépôt en
   lecture seule. Le bootstrap devra vérifier les ressources/imports et contrats
   de keywords réellement présents. Le digest configuré est celui du contrat
   existant ; sa présence locale et sa conformité sont à vérifier avant bootstrap.
4. Soumettre l'overlay et ses effets à validation : le Runner peut nécessiter le
   socket Docker et des conteneurs de vérification physique. Cette capacité donne
   des droits importants sur Docker et **n'est pas incluse** dans la stack actuelle.
5. Après validation seulement : fournir un jeton Runner propre au laboratoire,
   router temporairement le backend du laboratoire vers ce Runner et activer le
   bootstrap local pour le seul projet seed de cette base. Appeler `prepare-local`
   et vérifier `READY`, la signature, les empreintes et l'admissibilité courante.
6. Arrêter le Runner de bootstrap et rétablir le Compose normal du laboratoire
   (`prepare-local` désactivé, Runner non joignable), sans supprimer les volumes,
   attestations ou clés. La preview IA lit/revérifie ces preuves persistées ; elle
   n'a pas besoin de lancer une exécution Runner.
7. Tester Ollama réel seulement dans une phase ensuite autorisée, via les parcours
   Angular → preview cohérente → création DRAFT décrits dans
   `p37-ai-generation-regression-audit.md`. V4 expirée reste un refus légitime.

Aucun appel à ce mécanisme, Runner, dry-run Robot ou modification de catalogue n'a
été effectué. Une autorisation distincte est nécessaire pour cette procédure ; la
livraison du Compose ne constitue pas son exécution.

## Vérifications exécutées et limites

- `docker compose -p edupilot-ollama-lab --env-file integration/ollama-lab.env.example -f docker-compose.ollama-lab.yml config --quiet` : **réussi**, Docker Compose v5.5.0.
- `python3 integration/test_ollama_lab_config.py` : **15 tests réussis**, aucun échec.
  Syntaxe/rendu, variables requises, ports, portée des ressources, identité,
  plafond de permissions, proxy, absence de Runner/socket et clé publique dédiée.
- Inspection en lecture seule des images : tags P3.7 proposés absents du Docker
  accessible ici ; aucun pull, remplacement ou reconstruction effectué.
- Aucune collision de ports détectée dans les Compose existants ou lors du bind
  local temporaire. Vérification Windows effective toujours requise.
- `git diff --check` ciblé sur les quatre nouveaux fichiers : **réussi**.

Les tests utilisent uniquement l'exemple sans secrets et `compose config` ; ils ne
lisent pas `.env.integration` ou les clés P3.7 et ne se connectent à aucune base.
`config --quiet` ne démontre ni l'existence des images/secrets montés, ni leur
compatibilité binaire, ni le démarrage de l'application. Les tests backend/Angular
ne sont pas relancés : aucun code applicatif n'a changé dans cette intervention.

Risques résiduels : secrets d'environnement visibles à l'administrateur Docker,
identité simulée partagée entre utilisateurs du laboratoire, consommation mémoire
Ollama pouvant ralentir D6 sur le même hôte, délais Ollama Java non explicitement
bornés dans le code actuel, et délai Nginx de `/api/test-projects` à vérifier lors
d'une future génération réelle. Le réseau bridge autorise la sortie : l'absence de
réseau partagé n'est pas un pare-feu interdisant tout accès aux ports publiés de
l'hôte. Les URL de base/Runner sont fixées ici pour éviter une connexion accidentelle
à P3.7 ; aucune politique pare-feu de l'hôte n'a été modifiée.

## Étape 33 — Runner V4 temporaire

La préparation du Runner isolé, les contrôles cryptographiques réutilisés, le risque
lié au socket Docker, les commandes PowerShell 5.1 et le retour au mode normal sont
documentés dans [ollama-lab-v4-runner.md](ollama-lab-v4-runner.md).
L'overlay `docker-compose.ollama-lab.runner.yml` n'est jamais inclus dans le mode
normal. Son démarrage et l'appel `prepare-local` nécessitent une autorisation
humaine distincte. Les secrets existants du laboratoire sont conservés.

Attention : `prepare-local` dispose d'une exemption de jeton administratif locale
préexistante lorsqu'il est activé ; le contrôle `PROJECT_ACCESS` reste appliqué.
L'attestation expire (15 minutes dans l'overlay) : sa persistance ne rend pas
l'admissibilité permanente après arrêt du Runner.

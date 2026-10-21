# Environnement d’intégration isolé (phases 5.2 à 5.5.4)

La validation 5.5.4 est clôturée avec un **GO limité à `edupilot-it`**. Les preuves, le périmètre et les limites sont consignés dans [la note de validation](../docs/phase-5.5.4-integration-validation.md). La phase 5.6 est à l’état de conception : [document de conception](../docs/phase-5.6-design.md).

Ce dossier prépare, sans le démarrer, un stack Compose portant le projet `edupilot-it` : PostgreSQL, AI, Runner, l’application cible, l’interface de test et quatre volumes nommés `edupilot-it-*`. Il ne référence ni les volumes de l’environnement actif (`postgres_data`, `edupilot-robot-*`), ni son réseau `edupilot-network`, ni ses clés.

## Préparation Windows PowerShell

```powershell
Copy-Item .\integration\.env.integration.example .\integration\.env.integration
.\integration\Generate-Test-CertificationKeys.ps1
# Renseigner ensuite uniquement les chemins des deux clés créées et les trois secrets de test dans integration/.env.integration.
.\integration\Assert-IntegrationIsolation.ps1
```

Le script utilise `openssl` local lorsqu'il est disponible. Sinon, il lance uniquement un conteneur temporaire `alpine:3.20` épinglé par digest, vérifie le montage Windows du dossier `.edupilot-secrets\integration`, installe OpenSSL dans ce conteneur éphémère et produit :

- `runner-ed25519-private.der` : PKCS#8 DER, monté uniquement dans le Runner ;
- `runner-ed25519-public.der` : SPKI/X.509 DER, monté uniquement dans AI.

Il ne démarre aucun service Compose, n'affiche aucun contenu de clé et vérifie que la clé publique est bien dérivée de la clé privée. Si une paire existe, il refuse toute écriture ; un remplacement exige explicitement `-Force -ConfirmOverwrite`.

Test de génération et de vérification sous Windows PowerShell :

```powershell
.\integration\Generate-Test-CertificationKeys.ps1
Get-Item ".\.edupilot-secrets\integration\runner-ed25519-*.der" | Select-Object Name, Length
```

Le chemin peut être changé sans jamais viser les clés actives, par exemple :

```powershell
.\integration\Generate-Test-CertificationKeys.ps1 -OutputDirectory "D:\dev\IA\EduPilot-project\.edupilot-secrets\integration"
```

`.edupilot-secrets/` est exclu de Git. Après la génération, reporter les deux chemins absolus dans `integration/.env.integration`; l'exemple est déjà configuré pour `D:\dev\IA\EduPilot-project`.

`Assert-IntegrationIsolation.ps1` ne révèle aucune valeur de secret, valide Compose avec `config --quiet`, vérifie les noms de volumes/réseau et exige par défaut 8 GiB libres dans le stockage Docker. Il ne démarre rien.

Après validation explicite seulement :

```powershell
docker compose -p edupilot-it --env-file .\integration\.env.integration -f .\docker-compose.integration.yml up --build -d
.\integration\Test-ScenarioLifecycle.ps1
# Vérification locale du décodeur de listes, y compris System.Object[] (sans API ni secret).
.\integration\Test-ExecutionResilience.Syntax.ps1
.\integration\Test-ExecutionResilience.ps1 -SelfTest
# Lecture seule : les identifiants sont requis quand .state.json est absent ou incomplet.
.\integration\Test-ExecutionResilience.ps1 `
  -ScenarioId '2eb118d1-9aa3-4a90-9e15-f962d28303e2' `
  -PublishedVersionId 'c2ce6d2c-8da8-4c73-973a-c09a508e70b1' `
  -ExistingExecutionId '63b7912d-390a-4798-8fa5-188200b53e7c'

# Crée une exécution isolée et redémarre exclusivement le Runner edupilot-it.
.\integration\Test-ExecutionResilience.ps1 `
  -ScenarioId '2eb118d1-9aa3-4a90-9e15-f962d28303e2' `
  -PublishedVersionId 'c2ce6d2c-8da8-4c73-973a-c09a508e70b1' `
  -IncompatibleVersionId '2d26349f-c2c3-48d7-ab39-1899180ff076' `
  -ExistingExecutionId '63b7912d-390a-4798-8fa5-188200b53e7c' `
  -RunMutationTests -AllowRunnerRestart

# Reprendre uniquement la résilience Runner : aucune nouvelle exécution Robot.
.\integration\Test-ExecutionResilience.ps1 `
  -ScenarioId '2eb118d1-9aa3-4a90-9e15-f962d28303e2' `
  -PublishedVersionId 'c2ce6d2c-8da8-4c73-973a-c09a508e70b1' `
  -ExistingExecutionId '63b7912d-390a-4798-8fa5-188200b53e7c' `
  -RunnerResilienceOnly
```

Arrêt conservant les artefacts d’intégration pour diagnostic :

```powershell
docker compose -p edupilot-it --env-file .\integration\.env.integration -f .\docker-compose.integration.yml stop
```

La suppression des ressources d’intégration, si elle est ultérieurement autorisée, doit être ciblée sur `edupilot-it` et ne doit jamais utiliser `docker compose down -v` ni une commande de nettoyage globale.

## Validation isolée de V8 Replay

Le déploiement contrôlé Windows est automatisé par `Deploy-ReplayV8-Isolated.ps1` :

```powershell
.\integration\Deploy-ReplayV8-Isolated.ps1
.\integration\Deploy-ReplayV8-Isolated.ps1 -ConfirmDeploy
.\integration\Deploy-ReplayV8-Isolated.ps1 -PostDeployVerify
```

Le premier mode est strictement en lecture seule. Le second exige `desktop-linux`, V1–V7 sans V8, les six labels Compose `edupilot-it`, PostgreSQL healthy et crée une sauvegarde/manifest avant de reconstruire le seul service `ai`.

Après une migration V8 déjà réussie, utiliser exclusivement le troisième mode :

```powershell
.\integration\Deploy-ReplayV8-Isolated.ps1 -PostDeployVerify
```

`-PostDeployVerify` ne reconstruit rien, ne redémarre aucun conteneur, n'applique aucune migration et ne restaure aucune sauvegarde. Il exige V1–V8, vérifie la colonne et les contraintes V8, les six identités Compose, PostgreSQL healthy, l'intégrité des rapports physiques et le refus `401` du Replay sans jeton. La disponibilité AI est vérifiée par `GET /api/test-projects/00000000-0000-0000-0000-000000000001`, qui doit répondre exactement `200`. Ce choix remplace `/actuator/health` : Spring Actuator n'est pas exposé par EduPilot-ai et son `404` ne constitue pas une panne applicative.

La sauvegarde et le manifeste attendus pour cette intervention sont respectivement `backups/edupilot-it-before-v8-deployment-20261018-152218.dump` et `backups/edupilot-it-reports-20261018-152218.sha256`. Le script précédent n'a pas persisté de snapshot SQL ni les identifiants des conteneurs avant migration. Le mode post-déploiement le signale donc explicitement : il peut confirmer l'état courant, la présence de la sauvegarde et l'égalité des fichiers de rapports au manifeste, mais ne prétend pas prouver l'égalité avant/après des compteurs SQL ni des identifiants des cinq autres conteneurs.

Avant une reprise après une erreur Docker Compose, exécuter l'auto-test sans Docker :

```powershell
.\integration\Deploy-ReplayV8-Isolated.ps1 -SelfTest
```

Sous Windows PowerShell 5.1, valider aussi le parseur avant toute vérification réelle :

```powershell
$tokens = $null
$errors = $null
[System.Management.Automation.Language.Parser]::ParseFile((Resolve-Path .\integration\Deploy-ReplayV8-Isolated.ps1), [ref]$tokens, [ref]$errors) | Out-Null
$errors
```

La sortie doit être vide. Les auto-tests ne contactent ni Docker ni PostgreSQL ; ils couvrent notamment le statut HTTP exact `200`, le rejet du `404`, la gestion stderr/`$LASTEXITCODE`, les propriétés JSON absentes sous `Set-StrictMode`, le manifeste de rapports et l'historique Flyway attendu par le mode post-déploiement.

Les messages de progression Docker écrits sur stderr sont conservés dans la console ; seul `$LASTEXITCODE` détermine désormais le succès d'une commande native.

## Certification réelle Replay — lot 2

`Test-ReplayRealLot.ps1` certifie uniquement la stack Docker Desktop `edupilot-it`. Sans option, il réalise les précontrôles en lecture seule et affiche la campagne prévue. `-SelfTest` ne contacte ni Docker, ni PostgreSQL, ni l'API. Seul `-ConfirmRun` envoie les trois Replays réels nécessaires : V1 PASSED, V2 FAILED et un second Replay V1 avec une nouvelle clé.

```powershell
.\integration\Test-ReplayRealLot.ps1 -SelfTest
.\integration\Test-ReplayRealLot.ps1
.\integration\Test-ReplayRealLot.ps1 -ConfirmRun
.\integration\Test-ReplayRealLot.ps1 -VerifyExistingRun
```

Le dernier mode exige le contexte `desktop-linux`, les six labels Compose `edupilot-it`, PostgreSQL healthy, V8 réussie une seule fois, les deux sources de référence et leurs versions PUBLISHED. Le jeton est lu uniquement depuis `IT_EDUPILOT_ADMIN_TOKEN` et n'est jamais affiché. La campagne contrôle les liens `replayed_from_execution_id`, l'idempotence séquentielle, une nouvelle clé, les refus HTTP 401, les états interdits déjà présents sans en créer artificiellement, la conservation des sources et de leurs rapports, ainsi que les trois rapports des nouveaux Replays. Son rapport JSON est écrit sous `integration/reports/`.

L'injection d'une panne Runner ambiguë est explicitement `SKIPPED` si aucun injecteur isolé et réversible n'existe déjà : le script ne redémarre, ne reconstruit et ne perturbe aucun service partagé. Les états STARTING, QUEUED, RUNNING et UNKNOWN sont testés uniquement lorsqu'une source réelle de cet état existe ; sinon ils sont signalés `SKIPPED` et restent couverts par les tests backend automatisés.

Après une campagne réelle déjà terminée, `-VerifyExistingRun` est le seul mode à utiliser pour finaliser les preuves. Il n'envoie aucun `POST`, ne lit aucun jeton et ne crée aucune exécution : il contrôle les trois Replays connus, leurs origines, statuts, métadonnées et fichiers de rapports, les compteurs `1|2|7|15|3`, les sources historiques et les six services. Il écrit seulement un rapport JSON local sous `integration/reports/`. Les contrôles RBAC métier et injection de panne Runner y figurent explicitement comme `SKIPPED` : l'application ne possède pas encore de RBAC métier et aucun injecteur Runner isolé/réversible n'est disponible.

`Test-FlywayV8-Isolated.ps1` valide la migration V8 sur une restauration éphémère du dump CUSTOM, sans se connecter à PostgreSQL `edupilot-it`, sans Compose et sans monter le moindre volume existant. Il crée un conteneur nommé `edupilot-v8-validation-<id>` et un volume neuf `edupilot-v8-validation-data-<id>`, sans port publié ni réseau Docker. À la fin, il supprime uniquement ces deux ressources qu'il vient de créer ; `-KeepTemporaryResources` est une option explicite de diagnostic.

Le script est protégé par `-ConfirmRun`, vérifie le dump et le SQL V8 avant tout démarrage, restaure avec `pg_restore`, contrôle V1–V7 et l'absence de V8, compare les compteurs historiques avant/après, puis applique le fichier V8 directement sur la copie. Il vérifie la colonne, les contraintes et l'index, et prouve le rejet interprojet et d'auto-référence dans une transaction systématiquement annulée. L'application directe du SQL est volontaire : l'historique Flyway du dump doit rester à V7 afin de démontrer l'état pré-migration.

Commande PowerShell, à exécuter uniquement après revue :

```powershell
.\integration\Test-FlywayV8-Isolated.ps1 -ConfirmRun
```

Pour conserver temporairement le conteneur et son volume après un échec afin de diagnostiquer la copie seulement :

```powershell
.\integration\Test-FlywayV8-Isolated.ps1 -ConfirmRun -KeepTemporaryResources
```

Cette validation ne lance aucun Replay Robot et ne rend pas V8 validée tant que la commande réelle n'a pas produit exclusivement des contrôles `PASS`.

Avant toute tentative Docker, le contrôle de propriété des ressources temporaires peut être vérifié sans Docker ni PostgreSQL :

```powershell
.\integration\Test-FlywayV8-Isolated.ps1 -SelfTest
```

Il couvre l'absence normale d'un label Compose sur `docker run`, le refus d'un label Compose, l'absence du label propriétaire `com.edupilot.validation=flyway-v8`, une ressource sans labels et la présence des conversions `::text` requises dans la requête PostgreSQL de contrôle de FK.

## Périmètre des tests

`Test-ScenarioLifecycle.ps1` certifie, prouve physiquement, valide et active **uniquement** le catalogue créé par les migrations dans PostgreSQL `edupilot_it`; il crée ensuite une V1 publiée PASSED, une V2 DRAFT refusée à l’exécution, puis une V2 publiée FAILED. Il vérifie la présence des trois métadonnées de rapports.

`Test-ExecutionResilience.ps1` est en lecture seule par défaut : il contrôle l’appartenance, le statut et les rapports d’une exécution existante. `-RunMutationTests` active les tests idempotents séquentiels et concurrents avec une clé nouvelle. `-AllowRunnerRestart` autorise séparément le redémarrage du seul Runner, après vérification du label Compose `edupilot-it`. Toute absence de preuve est conservée hors de `PASSED`.

`-RunnerResilienceOnly` active le contrôle Docker puis le redémarrage Runner sans créer d’exécution. Les labels sont lus avec `docker inspect --format '{{json .Config.Labels}}'` puis analysés en JSON, ce qui évite les problèmes de guillemets des templates Go sous Windows PowerShell 5.1.

Les scripts de cycle et de résilience n’utilisent pas de SQL direct. Seul `Test-FlywayV8-Isolated.ps1` applique explicitement V8 à sa copie PostgreSQL temporaire ; les mutations API portent le header administrateur de test uniquement. L’image Robot référencée est épinglée par digest. Les dossiers source `EduPilot-web/e2e/tests` et `resources` sont montés lecture seule seulement comme graines : l’entrypoint du Runner copie les fichiers vers `edupilot-it-suites` et `edupilot-it-resources`, deux volumes nouveaux.

## Conditions bloquantes avant démarrage

- L’image `edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f` doit être disponible localement ou récupérable.
- Le socket Docker est volontairement donné au Runner, car son exécuteur crée les conteneurs Browser temporaires. Le code et les images de cet isolat doivent donc être considérés comme approuvés.
- Prévoir 6–8 GiB libres : builds Maven/Node, PostgreSQL, images Browser et rapports. Dans le sandbox observé, il reste environ 980 MiB ; il est donc insuffisant et aucun démarrage ne doit être tenté sans extension de l’espace Docker ou nettoyage ciblé autorisé par son propriétaire.
- Le test PASSED dépend des sélecteurs de l’application cible et de la version présente dans le snapshot de `common.robot`; aucun fichier Robot n’est modifié par cette préparation.
## Validation Maven de la phase 6.1

`Test-BusinessUnderstandingLot.ps1` n'accorde plus de PASS sur le seul texte
`BUILD SUCCESS`. Il vérifie le code retour Docker/Maven, les rapports Surefire
fraîchement produits, les échecs/erreurs/ignorés, la cohérence entre l'attribut
`tests` et les éléments `testcase`, ainsi que les deux suites obligatoires de
la phase 6.1 et de Flyway V8. Un rapport JSON est conservé même en cas d'échec.

Le Maven conteneurisé monte uniquement le socket Docker utilisé par le
processus de test et définit `DOCKER_HOST`,
`TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` et
`TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal`. Ryuk reste activé
explicitement ; ses avertissements sont capturés et empêchent un verdict GO.
Le script ne désactive pas Ryuk et ne supprime aucune ressource Docker.

```powershell
.\integration\Test-BusinessUnderstandingLot.ps1 -SelfTest
.\integration\Test-BusinessUnderstandingLot.ps1
.\integration\Test-BusinessUnderstandingLot.ps1 -ConfirmRun
```

Le mode `-ConfirmRun` doit être exécuté depuis Windows PowerShell avec Docker
Desktop `desktop-linux`. Le Sandbox ne doit pas être utilisé pour valider
Testcontainers contre un moteur différent.

Le `SelfTest` matérialise explicitement les `List[T]` avant la sérialisation
JSON afin d'éviter l'exception de liaison « Les types des arguments ne
correspondent pas » de Windows PowerShell 5.1. En cas de régression, il affiche
la ligne et la fonction de génération du rapport avant de relancer l'exception
originale.

Les éléments `<skipped/>` sont lus via la collection de propriétés XML (ils ne
sont pas présents sur chaque `testcase`). Le test historiquement ignoré
`FlywayV7PostgresIntegrationTest.v7AcceptsSafePathsAndRejectsUnsafeReferencesAndHashes`
est signalé dans le rapport mais n'est pas une suite obligatoire. À l'inverse,
un test ignoré dans `TestSpecificationAnalysisServiceTest` ou
`FlywayV8UpgradePostgresIntegrationTest` reste bloquant.

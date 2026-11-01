# Catalogue Robot des nouveaux projets

## Diagnostic et choix

`POST /api/test-projects` appelle `TestProjectService.createProject`. La persistance utilise
JdbcTemplate et des records, pas JPA. Avant ce correctif, seuls le projet et les permissions
étaient insérés, avec `robot_configured=false`. V2 initialise le catalogue uniquement pour
l'UUID historique. `ProjectRobotCatalogService.loadRequiredForGeneration` refuse un profil
absent (`CATALOG_CONFIGURATION_INVALID`), traduit en HTTP 409
`PROJECT_ROBOT_CATALOG_UNAVAILABLE` par les handlers de génération. La maintenance locale
existante ne cible que le projet historique.

Une certification V4 ne peut pas être partagée entre projets : `CertificationVerifier`
vérifie le projet, la version, le nonce, le manifeste, l'identité du Runner, l'image et la
signature Ed25519. Le choix est donc un **catalogue par projet**, avec ressources approuvées
partagées dans le registre. Aucune configuration personnalisée ni attestation historique
n'est copiée.

## Création et reprise

`StandardRobotCatalogProvisioning.initializeIfAbsent` verrouille le projet et initialise,
dans la transaction de création, uniquement un catalogue entièrement absent :

- association à la ressource approuvée `common` / `common.robot` ;
- profil standard, initialement inactif ;
- keywords et arguments issus de `robot-keywords-v1.json`, identifiants propres au projet ;
- activation du moteur Robot (`robot_configured`), distincte de l'admission V4 ;
- suivi durable V20 en état `PENDING`.

Une erreur d'initialisation annule la transaction. Les profils, associations ou keywords
préexistants ne sont jamais complétés par supposition. La version initiale reste 1 ;
une relance conserve les identifiants et ne crée aucun doublon.

Après commit, si le profil **local seul** et
`edupilot.local.catalog-preparation.enabled=true` sont explicitement actifs, le traitement
exécute le parcours existant : validation logique → certification réelle par le Runner →
vérification cryptographique → promotion des preuves physiques → activation → admission V4.
Les ressources et keywords sont vérifiés par les mécanismes existants du Runner ; aucun
statut `READY` ne remplace l'admission normale. La requête de création attend cette première
tentative ; son succès HTTP 201 ne garantit pas à lui seul la réussite du Runner.

`LocalProjectCatalogProvisioning` reprend les projets suivis toutes les 60 secondes
(paramètres `edupilot.local.catalog-provisioning.initial-delay-ms` et `interval-ms`). Un
verrou consultatif PostgreSQL par projet évite les certifications concurrentes. Une
certification éligible est réutilisée. Les états sont `PENDING`, `READY`, `BLOCKED` ou
`REVIEW_REQUIRED`, avec un diagnostic sans secret. Une modification de version ou un échec
d'intégrité exige une revue ; elle n'est pas recertifiée silencieusement. Un profil inactif
est désormais signalé par `CATALOG_PROFILE_INACTIVE`. Le diagnostic de suivi est ajouté au
message HTTP 409 de l'endpoint d'éligibilité, sans modifier ses champs.

Une preuve ne peut pas remplacer l'empreinte différente d'une ressource utilisée par un
autre catalogue actif (`RESOURCE_SHARED_BY_ACTIVE_CATALOG`). Les attestations déjà
persistées sont conservées. Une empreinte identique peut recevoir une nouvelle vérification
physique sans invalider les projets existants.

## Projets précédemment créés

Dans Angular, sélectionner le projet puis **Catalogue Robot → Préparation E2E locale**.
Le bouton utilise l'endpoint existant `POST .../robot-catalog/prepare-local`, sous les
permissions serveur existantes. Il initialise seulement une configuration entièrement
absente puis utilise le même parcours V4. Un catalogue partiel/personnalisé reste inchangé :
ses erreurs de validation nécessitent une décision explicite de l'administrateur. Aucun
backfill destructif n'est appliqué aux anciens projets.

Angular sélectionne le nouveau projet après création. La préparation locale n'est affichée
qu'avec un contexte LOCAL et l'autorisation `CATALOG_MANAGE`. Le serveur reste l'autorité.
Les états d'éligibilité et erreurs 409 continuent d'utiliser les services Angular existants.

Le provisionnement du catalogue ne crée pas d'environnement cible ni de scénario. Pour
publier/exécuter, choisir un environnement du projet correspondant à l'application testée ;
les URL d'un autre projet ne sont jamais copiées. Les règles de publication et d'exécution
restent inchangées. Hors mode local, la configuration reste explicitement en attente de la
certification autorisée par l'exploitation ; aucune maintenance locale n'est activée.

## Vérification Windows

```powershell
.\integration\EduPilot.ps1 -Command Update
.\integration\EduPilot.ps1 -Command Verify -Functional -MultiProject
```

Le second contrôle vérifie le projet historique, crée un projet de test dédié, vérifie son
admission V4 puis les previews D6 et Ollama `/eleves` et `/cours` dans le même environnement.
Les contrats HTTP 201, le projet et les deux étapes/arguments sont contrôlés. Le projet de
test est conservé et son identifiant affiché. Aucun DRAFT, publication ou exécution n'est
créé par cette commande. Le contrôle normal reste inchangé sans `-MultiProject`.

Depuis Angular : créer un projet standard, vérifier sa sélection et son éligibilité, puis
saisir « Ouvrir la page des élèves et vérifier que le titre de la page est élèves ». Répéter
en mode déterministe et sur `/cours`. Valider publication/exécution uniquement avec des
scénarios de test dédiés et l'environnement cible approprié.

## Tests et limites

`StandardRobotCatalogProvisioningPostgresTest` exige une base PostgreSQL vierge dédiée :
`-Dedupilot.provisioning.jdbc-url=jdbc:postgresql://127.0.0.1:PORT/edupilot_provisioning_test`
(utilisateur `provisioning_test`). Il utilise le vérificateur Ed25519 réel mais un Runner
simulé et Ollama simulé. Il ne constitue pas une certification physique ni un test LLM réel.
Les tests couvrent transactions, après-commit, concurrence, isolation, reprise, préservation,
refus V4 et assemblage des deux modes sur les nouveaux catalogues.

La validation Docker Desktop/Angular et les appels Ollama réels doivent être exécutés sur
l'installation Windows lorsqu'elle n'est pas accessible depuis le sandbox. Ne pas annoncer
ces critères réussis sur la seule base des tests simulés.

### Résultats du sandbox (1 novembre 2026)

- Java : 529 tests de non-régression/sécurité/REST et 18 tests PostgreSQL de provisionnement
  réussis ; aucun échec, erreur ou test ignoré dans ces sélections. Les 18 derniers tests
  ont été rejoués sur le code final après l'ajout du refus des ressources partagées incompatibles.
- Angular : `npm run test:unit`, 659 réussis, aucun échec, un test historique ignoré
  (`Workflow Center garde l’IA par défaut…`, sélecteur de projet vide). Les quatre nouveaux
  cas couvrent sélection après création, erreur 409, réparation multiprojet et garde locale.
- Build Angular : `npm run build` réussi, avec les avertissements existants du compilateur.
- Configuration : 65 tests Python réussis (`test_dev_config.py`, `test_security_context.py`,
  `test_secret_acl.py`, `test_operations.py`, `test_ollama_lab_config.py`,
  `test_ollama_lab_runner_config.py`). Compose est seulement rendu/validé, jamais démarré.
- PowerShell 7.4/Linux : 57 contrôles réussis via `Test-EduPilotOperations.ps1`,
  `Test-EduPilotLifecycle.ps1`, `Test-EduPilotDev.ps1 -SelfTest`. Docker et HTTP sont simulés.
  Cela ne prouve pas une exécution native Windows PowerShell 5.1.

Aucune validation physique V4, génération Ollama réelle, publication, exécution Robot ou
session navigateur Docker Desktop n'a été réalisée dans ce sandbox. Les ports/services de
l'installation Windows ne sont pas accessibles. La validation Windows ci-dessus et le test
Angular sur des scénarios dédiés restent requis avant l'acceptation de bout en bout et la
création du commit distinct demandé.

## Fichiers du correctif

```text
EduPilot-ai/src/main/java/com/scholarmba/ai/project/service/TestProjectService.java
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/controller/LocalDemoCatalogPreparationController.java
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/controller/ProjectRobotCatalogAdminController.java
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/service/LocalDemoCatalogPreparationService.java
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/certification/RobotCatalogPhysicalProofService.java
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/project/ProjectRobotCatalogService.java
EduPilot-ai/src/test/java/com/scholarmba/ai/robot/catalog/certification/RobotCatalogPhysicalProofServiceTest.java
EduPilot-test-web/src/app/features/projects/projects.component.ts
EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.component.ts
EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.spec-runner.ts
EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts
integration/EduPilot.ps1
integration/Test-EduPilotDev.ps1
integration/Test-EduPilotLifecycle.ps1
integration/test_operations.py
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/service/LocalProjectCatalogProvisioning.java
EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/service/StandardRobotCatalogProvisioning.java
EduPilot-ai/src/main/resources/db/test-platform/V20__track_robot_catalog_provisioning.sql
EduPilot-ai/src/test/java/com/scholarmba/ai/robot/catalog/admin/service/StandardRobotCatalogProvisioningPostgresTest.java
docs/multiproject-v4-provisioning.md
```

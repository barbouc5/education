# P3.7 — Permissions persistantes des projets (V17)

## Diagnostic et politique

`LocalDraftSecurity` résolvait les droits comme le produit de deux listes de
configuration : UUID de projets et permissions. La création enregistrait un
projet sans enregistrer de créateur ni de droits. Un projet visible dans la
liste pouvait donc recevoir `403 PROJECT_PERMISSION_DENIED` sur les API protégées,
y compris l'historique vide et les options de suppression. L'environnement
Robot n'est pas la cause de ce refus.

Le modèle réutilise `ActorIdentity`, les six permissions de
`ProjectAuthorizationService` et son implémentation `LocalDraftSecurity`.
Les droits historiques configurés restent inchangés. Pour un projet nouvellement
créé, les droits sont enregistrés dans la même transaction Spring que le projet.
Une erreur d'attribution annule aussi la création. Les lectures interrogent
PostgreSQL ; aucun cache ou état d'une instance n'est source d'autorisation.

| Permission explicite | Usage |
|---|---|
| PROJECT_ACCESS | Consultation, historique, accès au projet et à sa configuration |
| CREATE_DRAFT | Création de scénarios et de versions DRAFT |
| VALIDATE_SCENARIO | Validation métier |
| PREPARE_ROBOT_SOURCE | Préparation de la source Robot |
| PUBLISH_SCENARIO | Publication |
| EXECUTE_SCENARIO | Exécution et rejeu |

La liste attribuée est **l'intersection** de ces six permissions et de
`edupilot.security.local-mock.permissions`. Sans `PROJECT_ACCESS`, la création
en mode d'attribution est refusée avant insertion. Une permission retirée de la
configuration cesse immédiatement d'être utilisable par une instance redémarrée,
même si sa ligne existe en base. Ajouter une permission à la configuration
n'ajoute pas rétroactivement de ligne aux anciens projets.

Il n'existe pas de permission ADMIN ajoutée artificiellement. Modification,
environnements, catalogue et suppression conservent le jeton administratif
existant, auquel s'ajoute l'accès au projet. Les exemptions locales existantes
pour D6/validation/préparation locale sont conservées ; leurs conditions restent
applicables. Les permissions ne constituent jamais une preuve de validation,
de certification V4, de préparation D6 ou de publication V11. Aucun scénario
n'est automatiquement rendu admissible à l'exécution.

## Migration additive V17

`V17__persist_local_project_actor_permissions.sql` crée la table
`edupilot_test.test_project_actor_permission` et un index par identité.

- Clé primaire : projet, identité, origine de l'identité, permission.
- Référence au projet avec `ON DELETE RESTRICT` ; aucune cascade.
- Permission et origine contrôlées par contraintes SQL.
- Source `PROJECT_CREATION` ou `ADMINISTRATIVE_ATTACHMENT`.
- Identité d'attribution, référence opérateur, justification et date.
- **Aucun INSERT de rattachement ou de droits historiques dans la migration.**

V16 reste inchangée. La suppression autorisée d'un projet nettoie explicitement
ses seuls droits, dans la transaction de suppression, après les contrôles de
dépendances. Un échec annule le nettoyage. Les protections et traces existantes
de suppression sont conservées ; cette table ne crée pas une politique nouvelle
de conservation d'audit après destruction d'un projet.

## Activation explicite locale

Utiliser le nouvel overlay `docker-compose.p37.permissions.yml`, uniquement
avec le banc local P3.7. Il active :

```text
EDUPILOT_SECURITY_LOCAL_MOCK_CREATOR_PROJECT_GRANTS_ENABLED=true
```

Il conserve les paramètres déjà présents dans l'overlay P3.7 :

```text
SPRING_PROFILES_ACTIVE=local
EDUPILOT_SECURITY_LOCAL_MOCK_ENABLED=true
EDUPILOT_SECURITY_LOCAL_MOCK_ACTOR_ID=00000000-0000-0000-0000-000000000002
EDUPILOT_SECURITY_LOCAL_MOCK_PROJECTS=00000000-0000-0000-0000-000000000001
EDUPILOT_SECURITY_LOCAL_MOCK_PERMISSIONS=PROJECT_ACCESS,CREATE_DRAFT,VALIDATE_SCENARIO,PREPARE_ROBOT_SOURCE,PUBLISH_SCENARIO,EXECUTE_SCENARIO
```

La liste historique de projets reste nécessaire pour les accès historiques ;
aucun nouvel UUID n'est à y ajouter. Le drapeau est désactivé par défaut. Un
mock activé exige le profil `local`, éventuellement accompagné de `test`, et
refuse tout autre profil, notamment `integration`, recette et production.
Le drapeau sans identité locale ou sans dépôt persistant fait échouer le démarrage.

Les réplicas doivent partager PostgreSQL et la même configuration de sécurité.
L'identité simulée est partagée : toute personne pouvant l'utiliser partage
ses droits ; ce mécanisme ne démontre pas la propriété individuelle d'un projet.
L'accès au banc et au jeton administratif reste à contrôler. Le futur adaptateur
OIDC pourra réutiliser les interfaces et le stockage par identité/origine, mais
aucune attribution automatique de production n'est implémentée.

## Contrôles HTTP et compatibilité

Les routes contenant un `projectId` vérifié par Spring contrôlent PROJECT_ACCESS.
Les écritures de création DRAFT, validation, préparation, publication et
exécution exigent en plus leur permission dédiée. Les en-têtes d'identité
fournis par le client restent refusés. Les listes de projets ne proposent en
mode activé que les projets accessibles ; consulter ou sélectionner une carte
n'accorde aucun droit.

Les écritures historiques `/api/robot-scenarios/generate` et
`/api/robot-executions` contrôlent le projet résolu ainsi que la permission
dédiée et le jeton administratif. **Limite explicite** : la lecture historique
`GET /api/robot-executions/{runnerId}` et ses sous-routes n'ont pas d'association
persistante fiable à un projet. Dans le nouveau mode uniquement, elles sont
refusées avec `409 EXECUTION_PROJECT_CONTEXT_REQUIRED`. Utiliser les routes
versionnées `/api/test-projects/{projectId}/robot-executions/...`, qui restent
isolées par projet. Pas de déduction d'appartenance depuis un UUID Runner.

## Rattachement administratif ciblé de Test2

Aucune identité créatrice n'était enregistrée pour Test2 ; le code ne peut donc
pas prouver sa propriété. La procédure est un **rattachement administratif**,
à faire valider séparément par le responsable du banc.

L'outil autonome `Test2PermissionAttachment` :

1. Ne démarre ni serveur Spring, ni Flyway, ni tâche Runner.
2. Exige le mode local d'attribution et un drapeau opérateur supplémentaire.
3. Vérifie l'UUID `23d38e21-e510-4bcc-a5aa-6f17b23c12df`, le nom exact
   `EduPilot Test2` et l'identité simulée `00000000-0000-0000-0000-000000000002`.
4. Exige une référence opérateur et une justification explicites.
5. Sans `--apply=true`, n'écrit rien et affiche les permissions proposées et
   une empreinte de confirmation du projet et de la politique.
6. L'application exige le nom exact et cette empreinte ; une modification du
   projet ou de la politique impose une nouvelle vérification.
7. Insère transactionnellement les seules permissions manquantes, sans toucher
   aux environnements, scénarios ou autres projets. Une répétition est idempotente.
8. Enregistre opérateur/justification dans les lignes nouvelles et journalise
   l'application après commit. Une répétition ne remplace pas les traces initiales.

La référence humaine est déclarative, pas une identité humaine authentifiée ;
l'autorisation d'exécuter l'outil repose sur l'accès opérateur au conteneur et
aux identifiants PostgreSQL du banc. Aucun endpoint public d'attribution n'est ajouté.

## Commandes PowerShell — à exécuter manuellement après validation

Depuis la racine Windows, avec les fichiers et le nom de projet du déploiement
existant. Ces commandes ne démarrent ni Runner ni tests Robot. Le démarrage
backend applique V17 ; il ne rattache pas Test2.

```powershell
$compose = @('-p','edupilot-p37','--env-file','integration/.env.integration',
  '-f','docker-compose.integration.yml','-f','docker-compose.p37.e2e.yml',
  '-f','docker-compose.p37.permissions.yml')
docker compose @compose config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration Compose invalide.' }
docker compose @compose build ai
if ($LASTEXITCODE -ne 0) { throw 'Reconstruction échouée.' }
docker compose @compose up -d --no-deps ai
if ($LASTEXITCODE -ne 0) { throw 'Démarrage backend échoué.' }
docker compose @compose logs --tail 100 ai
```

Angular n'est pas modifié par cette intervention. Conserver les secrets et
surcharges existantes. Pour la procédure Test2, utiliser le même tableau
`$compose`, après déploiement réussi de V17. Renseigner la référence opérateur
et la justification approuvées, sans y mettre de secret.

**Vérification sans écriture** (ne pas ajouter `--apply=true`) :

```powershell
$operatorRef = Read-Host 'Référence opérateur'
$reason = Read-Host 'Justification du rattachement administratif'
$attachment = @('exec','-T',
  '-e','EDUPILOT_SECURITY_LOCAL_MOCK_TEST2_ATTACHMENT_ENABLED=true',
  'ai','java',
  '-Dloader.main=com.scholarmba.ai.project.security.admin.Test2PermissionAttachment',
  '-cp','/app/app.jar','org.springframework.boot.loader.launch.PropertiesLauncher')
docker compose @compose @attachment "--operator=$operatorRef" "--justification=$reason"
if ($LASTEXITCODE -ne 0) { throw 'Vérification Test2 refusée.' }
```

Contrôler le nom, l'UUID, l'identité et les permissions affichés ; conserver
l'empreinte `token`. **Ne pas exécuter l'étape suivante sans validation distincte
du rattachement et de sa justification.**

```powershell
$token = Read-Host 'Empreinte token du mode vérification'
$confirmation = Read-Host 'Saisir exactement EduPilot Test2 pour appliquer'
if ($confirmation -cne 'EduPilot Test2') { throw 'Rattachement annulé.' }
docker compose @compose @attachment '--apply=true' `
  "--confirm-name=$confirmation" "--expected-token=$token" `
  "--operator=$operatorRef" "--justification=$reason"
if ($LASTEXITCODE -ne 0) { throw 'Rattachement Test2 refusé.' }
```

## Fichiers de cette intervention

Dans `EduPilot-ai/src/main/java/com/scholarmba/ai/` :

- `project/security/LocalDraftSecurity.java`
- `project/security/ProjectActorPermissionRepository.java` (nouveau)
- `project/security/LocalProjectPermissionService.java` (nouveau)
- `project/security/LocalProjectWebSecurity.java` (nouveau)
- `project/security/LocalLegacyPermissionExceptionHandler.java` (nouveau)
- `project/security/AdminMutationFilter.java`
- `project/security/admin/Test2PermissionAttachment.java` (nouveau)
- `project/service/TestProjectService.java`
- `cleanup/DeletionService.java`
- `robot/controller/RobotScenarioController.java`
- `robot/execution/controller/RobotExecutionController.java`

Autres fichiers :

- `EduPilot-ai/src/main/resources/db/test-platform/V17__persist_local_project_actor_permissions.sql`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/project/security/CreatorProjectPermissionsTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/project/security/CreatorPermissionsPostgresIntegrationTest.java`
- `docker-compose.p37.permissions.yml`
- Ce document.

Les autres modifications présentes dans le répertoire de travail avant cette
intervention, notamment Angular et V16, sont conservées.

## Validation manuelle P3.7

1. Vérifier l'application de V17 et l'absence de rattachement rétroactif.
2. Avec le jeton administratif existant, créer un projet jetable ; vérifier
   sa sélection, la configuration et la lecture d'un historique vide (200).
3. Vérifier les options de suppression : droits insuffisants (403), dépendances
   bloquantes et projet admissible doivent rester distincts. Ne pas supprimer
   le projet historique ou Test2 pendant cette validation.
4. Redémarrer le backend, puis vérifier le même projet depuis un deuxième réplica
   configuré identiquement ; vérifier aussi le refus pour un autre UUID non autorisé.
5. Vérifier les refus sans jeton administratif. Les droits ne doivent pas rendre
   un catalogue non certifié ou un scénario non publié exécutable.
6. Après accord distinct seulement, effectuer le rattachement Test2, puis vérifier
   que ses données et les droits du projet historique n'ont pas changé.

Les tests avec mocks ne constituent pas une validation navigateur ou une
publication/exécution réelle. Aucun appel Runner ne doit être déclenché par la
vérification administrative ou l'attribution des permissions.

## Bilan des tests en sandbox

Exécution dans une copie isolée des sources, Java 21 et Maven 3.9.11 ; dépendances
Angular Linux réutilisées depuis un répertoire temporaire pour éviter les binaires
Windows du dépôt.

| Vérification | Résultat |
|---|---|
| Backend hors intégrations Docker, incluant les deux suites PostgreSQL natives isolées | 739 tests réussis, 0 échec, 0 ignoré |
| Nouveaux tests V17 inclus dans ce total | 27 réussis (13 PostgreSQL, 14 unitaires/HTTP) |
| Dernier contrôle ciblé V17 + filtre administratif après normalisation des chemins | 52 réussis, 0 échec, 0 ignoré |
| `npm run test:ui` | 120 réussis, 0 échec |
| `npm run test:workbench` | 105 réussis, 0 échec, 1 ignoré préexistant |
| `npm run build` | Réussi ; avertissements TypeScript existants de sources inutilisées |
| `mvn -B -DskipTests package` | Réussi ; outil administratif, V17 et PropertiesLauncher présents dans le JAR |
| `git diff --check -- EduPilot-ai EduPilot-test-web docs/p37-project-permissions-v17.md docker-compose.p37.permissions.yml` | Réussi |

Le contrôle global `git diff --check` signale une ligne vide finale préexistante
dans `docker-compose.p37.e2e.yml:100`, fichier laissé inchangé par cette intervention.
Le contrôle ciblé ci-dessus passe ; les nouveaux fichiers ont aussi été vérifiés.

Les tests PostgreSQL créent chacun une nouvelle base nommée aléatoirement sur
un serveur natif de scratch `127.0.0.1:55479`, rôle `deletion_test`. Ne pas
réutiliser une URL ou une base P3.7 pour ces tests. La migration de V16 vers V17
est vérifiée sans modification des lignes projet ; le rollback à la création
est provoqué après plusieurs insertions de droits. Les simulations de
redémarrage/réplica reconstruisent les services et le résolveur sur la même
base ; elles ne lancent pas un déploiement multi-réplicas réel.

Les tests du rattachement s'exécutent uniquement sur une fixture Test2 dans
cette base isolée : identité, nom, opérateur, empreinte, plafond de permissions,
idempotence et conservation des premières traces. Le parcours d'autorisation
validation/préparation/publication/exécution est vérifié sans appeler Runner ;
les tests métier existants vérifient séparément les refus D6/V11 et V4.

Commande PowerShell reproduisant la sélection backend, **uniquement après
provisionnement du PostgreSQL scratch décrit ci-dessus** :

```powershell
Push-Location EduPilot-ai
$selected = Get-ChildItem src/test/java -Recurse -Filter '*Test.java' |
  Where-Object {
    $_.BaseName -notlike '*PostgresIntegrationTest' -or
    $_.BaseName -in @('CreatorPermissionsPostgresIntegrationTest','DeletionPostgresIntegrationTest')
  } | ForEach-Object { $_.BaseName }
mvn -B "-Dtest=$($selected -join ',')" '-Dedupilot.deletion.scratch-port=55479' test
Pop-Location
Push-Location EduPilot-test-web
npm run test:ui
npm run test:workbench
npm run build
Pop-Location
git diff --check -- EduPilot-ai EduPilot-test-web docs/p37-project-permissions-v17.md docker-compose.p37.permissions.yml
```

Les suites PostgreSQL Testcontainers et les tests d'interopération Runner ne
font pas partie de ce bilan. Aucun test Robot Framework, déploiement applicatif,
rattachement Test2 ou modification de données P3.7 n'a été exécuté.

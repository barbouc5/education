# Corriger une version publiée

Le versionnement, l’allocation transactionnelle des numéros et la filiation V15 existaient déjà. Il manquait une dérivation depuis le plan publié, une édition DRAFT authentifiée et leur accès dans le centre Scénarios Angular. L’ancien POST de versions historiques ne produit pas la provenance requise par le cycle D6/V11 : il n’est pas utilisé pour cette fonctionnalité.

## Parcours

1. Dans **Scénarios**, sélectionner le projet et ouvrir la version PUBLISHED.
2. Cliquer sur **Créer une nouvelle version**. Le nouveau DRAFT est sélectionné et son éditeur ouvert.
3. Modifier uniquement le nom et les arguments existants. Les keywords, leur ordre et leur arité restent fixes.
4. Cliquer sur **Enregistrer**. La validation serveur reste l’autorité finale.
5. Ouvrir **Audits et validation métier**, relire et valider le contenu courant, puis préparer sa source avec les actions existantes.
6. Publier explicitement la nouvelle version, puis lancer son exécution. Ni la publication ni l’exécution ne sont automatiques.

Cas de référence : projet **EduPilot 2**, scénario `6ecf1bd6-6ee3-42f8-9dae-57eef5bbd933`, V1 `f995ad1e-76ba-4428-9926-9b108cb5f97d`. Conserver `/eleves` et remplacer uniquement le titre `élèves` par `Eleves | Scholar MBA`. V1 doit rester PUBLISHED avec son ancien argument et ses exécutions. Un résultat PASSED ne peut être confirmé que par une exécution Robot réelle.

## Garanties serveur

- Les trois opérations sont rattachées au projet, scénario et identifiant de version : GET/PUT `.../versions/{versionId}/structured-edit`, POST `.../versions/{versionId}/derive`.
- L’identité et les permissions proviennent du contexte serveur existant. Les écritures exigent CREATE_DRAFT et, dans le contexte local, l’action SCENARIO_UPDATE/MANAGE_PROJECT. Aucun jeton n’est demandé au navigateur.
- La dérivation exige une version publiée avec provenance vérifiable et un catalogue V4 physiquement admissible. Le numéro est alloué par le mécanisme verrouillé existant. Le nouveau DRAFT ne reçoit aucune validation, préparation, publication ou exécution de sa source.
- Toute édition DRAFT est reconstruite par le registre fermé des capacités et donne une **nouvelle** preview D6 signée. Son origine humaine structurée et la filiation sont enregistrées séparément. Elle n’est pas présentée comme la preuve originale de V1.
- Un jeton de révision lié au plan, à la description, au catalogue et à la preuve empêche les écrasements concurrents. Une clé d’idempotence persistée empêche une relance HTTP de créer une version supplémentaire.
- Après édition, la source courante est effacée, les empreintes changent, les anciennes approbations ne permettent plus de préparer/publier. Elles restent archivées, ainsi que leurs previews et préparations.
- Une réservation de publication durable, même interrompue, interdit l’édition. La publication peut être reprise avec son contenu initial.
- Le caractère `|` est accepté uniquement dans les arguments TEXT. Les variables, contrôles, retours ligne, tabulations, espaces doubles, longueurs et routes restent contrôlés. La source utilise des cellules séparées par quatre espaces ; le titre reste un argument littéral.

## Migration

`V21__structured_scenario_version_edits.sql` ajoute le journal immuable `test_robot_structured_edit`. La clé de préparation devient `(version_id, content_hash)` pour conserver les préparations successives d’un DRAFT. La référence de publication vérifie la préparation du même projet/scénario/version et son contentHash lorsqu’il figure dans la réservation V11. Les anciennes réservations conservent leur garantie de référence existante ; aucun audit ni contenu publié n’est réécrit. Les audits de révision bloquent une suppression qui détruirait leur traçabilité.

Aucune migration des plans existants, nouvelle clé HMAC ou recertification automatique n’est introduite. V20 est la migration du provisionnement multiprojet déjà présente dans le working tree ; elle reste distincte de ce changement.

## Validation Windows

Depuis la racine du dépôt, dans l’environnement unifié existant :

```powershell
.\integration\EduPilot.ps1 -Command Update
.\integration\EduPilot.ps1 -Command Verify -Functional
```

Puis effectuer le parcours ci-dessus à `http://127.0.0.1:14300/scenarios`. Ne modifier aucun argument de V1. Contrôler séparément les résultats de V1 et de la nouvelle version. Si d’autres versions existent déjà, le serveur alloue le prochain numéro disponible, pas nécessairement V2.

Aucune commande supplémentaire de certification, HMAC ou PostgreSQL n’est requise. Les previews du contrôle Functional couvrent la génération existante ; elles ne remplacent pas ce test d’édition/publication/exécution depuis le navigateur.

## Tests reproductibles

Depuis `EduPilot-ai` :

```text
mvn "-Dtest=!*Postgres*" test
```

Le test PostgreSQL est volontairement opt-in et exige une base **vide et jetable** nommée `edupilot_deterministic_version_test`, utilisateur `revision_test`, liée à localhost. Ne jamais le lancer contre la base Compose. Une fois cette base isolée préparée :

```text
mvn -Dtest=DeterministicVersionPostgresIntegrationTest -Dedupilot.deterministic-version.jdbc-url=jdbc:postgresql://127.0.0.1:55483/edupilot_deterministic_version_test test
```

Depuis `EduPilot-test-web` : `npm run test:unit` et `npm run build`. La nouvelle suite `npm run test:versions` est incluse dans test:unit.

Les tests PostgreSQL signent des attestations **de fixture** et publient des fichiers temporaires ; ils ne constituent pas une certification physique Runner réelle. Ils vérifient les admissions à l’exécution de deux versions, sans démarrer Robot. Les tests Angular utilisent HTTP simulé/JSDOM. Docker Desktop Windows, Ollama réel et l’exécution contre l’application cible restent à valider localement.

## Fichiers de cette mission

Backend (sous `EduPilot-ai/src/main/java/com/scholarmba/ai/`) :

- `robot/preview/StructuredScenarioVersionService.java`, `StructuredScenarioVersionController.java`, `StructuredScenarioVersionExceptionHandler.java`.
- `robot/scenario/preparation/ScenarioPreparationRepository.java`, `ScenarioSourcePreparationService.java`.
- `project/security/LocalOperationAuthorization.java`, `LocalProjectWebSecurity.java`.
- `robot/service/RobotPlanValidator.java`, `cleanup/DeletionService.java`.
- Migration V21 sous `src/main/resources/db/test-platform/`.

Tests Java sous `src/test/java/com/scholarmba/ai/` : `robot/preview/StructuredScenarioVersionControllerTest.java`, `StructuredScenarioVersionServiceTest.java`, `DeterministicVersionPostgresIntegrationTest.java`, `ScenarioPreparationServiceTest.java`, `robot/service/RobotPlanValidatorTest.java`, `project/security/LocalOperationAuthorizationTest.java`.

Angular : `package.json`, `tsconfig.versions-tests.json`, `src/app/core/services/robot-scenario-workflow-api.service.ts`, et sous `src/app/features/scenarios/` : `structured-version-editor.component.ts`, `structured-version-editor.spec-runner.ts`, `scenario-workflow-version-workspace.component.ts`, `scenario-workflow-card.component.ts`, `scenario-workflow-center.component.ts`, `scenario-workflow-center.models.ts`.

Cette documentation complète la liste. Les vingt fichiers déjà indexés pour le provisionnement multiprojet n’ont pas été réindexés ni modifiés par cette mission. Aucun commit n’est créé.

## Résultats obtenus dans le sandbox Linux

- `mvn "-Dtest=!*Postgres*" test` : 874 recensés, **873 réussis**, 0 échec, 1 ignoré (test Ollama réel non activé).
- `mvn -Dtest=DeterministicVersionPostgresIntegrationTest -Dedupilot.deterministic-version.jdbc-url=jdbc:postgresql://127.0.0.1:55483/edupilot_deterministic_version_test test` : **26 réussis**, 0 échec, 0 ignoré. PostgreSQL 16.4 temporaire, migrations V1–V20 puis V21, vérification de conservation des lignes et artefacts historiques.
- `npm run test:unit` : **668 réussis**, 0 échec, 1 ignoré préexistant ; les 9 tests de l’éditeur sont inclus. `npm run test:versions` rejoué après le dernier ajustement : 9/9. `npm run build` : succès, avertissements Angular existants.
- `PYTHONPATH=integration python3 -m unittest test_dev_config test_operations test_secret_acl test_security_context test_ollama_lab_config test_ollama_lab_runner_config` : 65 recensés, **64 réussis**, 1 ignoré (kustomize absent). La découverte générique initiale ne convient pas au test Nginx opt-in ; elle a échoué faute d’initialisation de son argument CLI. Aucun démarrage Docker Nginx n’a été effectué.
- Parseur Robot Framework **7.1.1**, appliqué à la source publiée exportée depuis la base jetable : exactement deux keywords, arguments `/eleves` et `Eleves | Scholar MBA` conservés. Analyse syntaxique réelle, sans exécution des keywords.
- `git diff --check`, `git diff --cached --check` et analyse Gitleaks des 26 fichiers de cette mission : succès, aucun secret détecté.

Les premiers essais ont détecté des défauts dans les fixtures (ancien niveau de migration PostgreSQL, fabrique Angular JIT, restubbing Mockito). Ils ont été corrigés ; les résultats ci-dessus proviennent des relances finales. Le serveur PostgreSQL jetable a été arrêté après les tests. Le daemon Docker accessible ne contient aucun conteneur `edupilot-it` ; l’installation Docker Desktop Windows n’a pas été modifiée.

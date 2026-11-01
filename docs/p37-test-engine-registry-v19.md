# P3.7 — Référentiel dynamique des moteurs de tests (V19)

Cette intervention complète V18 et remplace la liste d'options statique Angular
par un référentiel PostgreSQL. Aucun moteur Playwright n'est ajouté.

## Comportement et contrat

Le formulaire de création présente un véritable `select` natif, avec flèche
visible, libellé associé et navigation clavier native. Ses options proviennent de
`GET /api/test-projects/test-engines` :

```json
[{"code":"ROBOT_FRAMEWORK","label":"Robot Framework"}]
```

Le code technique est la valeur envoyée au POST ; Robot Framework est sélectionné
par défaut. Angular ne contient plus de liste de moteurs disponibles. Le code de
valeur par défaut et le libellé de secours en lecture seule pour les projets
historiques restent explicites ; ils ne produisent aucune option de création.

Le chargement est effectué une fois à l'ouverture de la page, indépendamment des
cycles de rendu. Pendant le chargement, après une erreur ou avec une liste vide,
le sélecteur et l'enregistrement d'un nouveau projet sont indisponibles. Une
explication et une action Réessayer sont proposées. Une garde dans `saveProject`
empêche aussi une soumission programmatique sans moteur confirmé par l'API.
L'édition des projets existants reste possible si le référentiel est indisponible.
Les abonnements sont nettoyés à la destruction du composant.

Le GET expose uniquement les entrées actives **et** prises en charge par l'enum
Java `TestEngine`. Un code arbitraire inséré et activé en base n'est ni retourné
ni accepté à la création. Il n'existe pas de nouvelle API d'administration des
moteurs et aucun droit nouveau n'est introduit.

À la création, le backend :

1. Conserve les vérifications d'autorisation existantes.
2. Résout le moteur demandé ou le défaut Robot Framework des anciens clients.
3. Vérifie sa prise en charge effective.
4. Vérifie l'entrée active en base avec un verrou `FOR SHARE`, conservé jusqu'au
   commit de la transaction de création. Une désactivation concurrente ne peut
   donc pas intervenir entre cette vérification et l'insertion.
5. Insère le projet et attribue ses permissions via la transaction existante.

Un moteur inactif ou non pris en charge est refusé en HTTP 400 avec le code
`PROJECT_TEST_ENGINE_UNSUPPORTED`, `field: testEngine` et un message précisant
qu'il est indisponible ou non pris en charge. Le refus intervient avant insertion.

Après création, le moteur reste en lecture seule. Les PUT qui changent sa valeur
restent refusés en HTTP 409 (`PROJECT_TEST_ENGINE_IMMUTABLE`). Les vérifications
Java, la contrainte des moteurs pris en charge et le trigger PostgreSQL de V18
restent inchangés. Désactiver un moteur dans le référentiel ne modifie pas les
projets existants ni leur configuration ou leurs droits.

## Migration V19

`EduPilot-ai/src/main/resources/db/test-platform/V19__add_test_engine_registry.sql`

- Nouvelle table `edupilot_test.test_engine` : `code VARCHAR(40)` clé primaire,
  `label VARCHAR(120) NOT NULL` non blanc, `active BOOLEAN NOT NULL DEFAULT FALSE`.
- Une seule entrée initiale : `ROBOT_FRAMEWORK`, `Robot Framework`, active.
- Clé étrangère de `test_project.test_engine` vers ce référentiel.
- Aucune modification des migrations existantes, notamment V16, V17 et V18.
- Aucune suppression ou modification des configurations, certifications,
  scénarios, publications, historiques ou permissions existants.

Une future prise en charge d'un moteur exigera son implémentation Java et son
cycle de génération/exécution, une nouvelle migration adaptée aux contraintes
SQL et l'initialisation contrôlée du référentiel. L'ajout d'une ligne ne suffit pas.

## Fichiers concernés

Backend, sous `EduPilot-ai/src/main/java/com/scholarmba/ai/project/` :

- `dto/TestEngineResponse.java` (nouveau) : contrat `code` / `label`.
- `controller/TestProjectController.java` : GET du référentiel.
- `repository/TestProjectRepository.java` : lecture PostgreSQL et verrou à la création.
- `service/TestProjectService.java` : exposition du référentiel et contrôle d'activation.
- `model/ProjectTestEngineException.java` : message de refus adapté.

Migration : fichier V19 indiqué ci-dessus.

Tests, sous `EduPilot-ai/src/test/java/com/scholarmba/ai/project/` :

- `repository/TestEnginePostgresIntegrationTest.java` : migrations V17→V18→V19,
  valeurs issues de PostgreSQL, filtrage des moteurs non implémentés, moteur
  inactif, défaut, persistance, projets existants et immutabilité SQL/REST.
- `service/TestProjectServiceTest.java` : refus avant insertion d'un moteur inactif,
  adaptation des fixtures à la vérification du référentiel.

Angular, sous `EduPilot-test-web/src/app/` :

- `core/models/project.models.ts` : modèle des options API, retrait de la liste statique.
- `core/services/test-project.service.ts` : appel GET du référentiel.
- `features/projects/projects.component.ts` : select dynamique, chargement,
  erreurs, reprise, protection des soumissions et apparence native explicite.
- `shared/ui/ui.spec-runner.ts` : fixtures API et tests des nouvelles interactions.

Documentation : ce rapport et renvoi depuis le rapport V18.

## Vérifications

Exécution dans des copies des sources sous `/tmp/edupilot-v17/check`, avec Java 21
et les dépendances Angular Linux. PostgreSQL natif de test isolé, port 55479,
bases à noms aléatoires. Aucune connexion aux données P3.7, aucun conteneur lancé,
aucun appel réel à Ollama/Runner ni test Robot Framework.

Commande backend, depuis `EduPilot-ai` :

```bash
mvn -Dtest=TestProjectServiceTest,TestProjectControllerTest,TestEnginePostgresIntegrationTest,CreatorPermissionsPostgresIntegrationTest,CreatorProjectPermissionsTest,DeletionPostgresIntegrationTest,AdminMutationFilterTest,LocalDraftSecurityTest,RobotScenarioGenerationServiceTest,RobotPlanPreviewServiceTest,DraftScenarioCreationServiceTest,LogicalDesignWorkflowTest,ScenarioPreparationServiceTest,ScenarioPublicationServiceTest,VersionedRobotExecutionServiceTest -Dedupilot.deletion.scratch-port=55479 test
```

Résultat : **276 tests réussis, aucun échec, erreur ou test ignoré**, dont huit
pour les moteurs avec PostgreSQL réel et douze tests du service projets.
Les tests couvrent aussi les permissions V17, les suppressions transactionnelles,
la génération IA simulée, D6, la préparation, la publication V11 et l'exécution
avec clients simulés. La suite historique Testcontainers de révisions est compilée
mais n'est pas exécutée ; Docker n'est pas utilisé.

Commandes frontend, depuis `EduPilot-test-web` :

| Commande | Résultat |
|---|---|
| `npm run test:ui` | 154 réussis, aucun échec |
| `npm run test:workbench` | 108 réussis, 1 test préexistant ignoré, aucun échec |
| `npm run test:contracts` | 132 réussis, aucun échec |
| `npm run build` | Réussi, avertissements existants de fichiers TypeScript inutilisés |
| `git diff --check -- EduPilot-ai EduPilot-test-web` | Réussi |

Les tests UI utilisent JSDOM : le rendu visuel, le menu déroulant natif du navigateur
et son usage tactile restent à vérifier dans P3.7. Aucune capture navigateur n'est
produite dans cet environnement. Les tests simulés ne prouvent pas une exécution
réelle avec Ollama ou Robot Runner.

## Reconstruction et déploiement P3.7 par l'opérateur

Commandes PowerShell à exécuter depuis la racine, en conservant le nom Compose,
l'environnement et les éventuels overlays Ollama/Runner réellement utilisés :

```powershell
$compose = @('-p','edupilot-p37','--env-file','integration/.env.integration',
  '-f','docker-compose.integration.yml','-f','docker-compose.p37.e2e.yml',
  '-f','docker-compose.p37.permissions.yml')
docker compose @compose config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration Compose invalide.' }
docker compose @compose build ai test-web
if ($LASTEXITCODE -ne 0) { throw 'Reconstruction échouée.' }
docker compose @compose up -d --no-deps ai
if ($LASTEXITCODE -ne 0) { throw 'Démarrage ai échoué.' }
docker compose @compose logs --tail 100 ai
```

Vérifier l'application de V19 par Flyway et la disponibilité de `ai`, puis :

```powershell
docker compose @compose up -d --no-deps test-web
if ($LASTEXITCODE -ne 0) { throw 'Démarrage test-web échoué.' }
docker compose @compose logs --tail 50 test-web
```

Aucune de ces commandes n'a été exécutée par l'agent. Ne pas réinitialiser les
volumes ou l'historique Flyway.

Dans le navigateur : ouvrir Nouveau projet, vérifier le GET `/api/test-projects/test-engines`,
le select visible et utilisable avec une seule option, le défaut Robot Framework,
puis le moteur en lecture seule dans un projet existant. Simuler une panne du GET
avec les outils réseau : la création doit être bloquée, l'erreur explicite et
Réessayer doit relancer la lecture. Aucun besoin de modifier une certification ou
de supprimer un projet pour cette validation.

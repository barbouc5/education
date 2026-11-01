# P3.7 — Préparation des projets aux moteurs de tests

> Complété par [le référentiel dynamique V19](p37-test-engine-registry-v19.md),
> qui remplace la liste statique Angular décrite ici.

## Comportement livré

Le menu principal affiche **Catalogues**, avec la route `/robot-catalog` conservée.
Le contenu et les opérations des catalogues Robot restent identiques.

La création d'un projet présente **Moteur de tests**, avec un seul choix :
**Robot Framework**, sélectionné par défaut. La valeur technique persistée est
`ROBOT_FRAMEWORK`. L'édition et les détails affichent ce moteur en lecture seule.
Aucune option Playwright, génération Playwright ou exécution Playwright n'est ajoutée.

## Modèle, contrat REST et immutabilité

Le modèle Java `TestProject` reçoit `TestEngine testEngine`. L'enum ne contient que
les moteurs actuellement pris en charge : `ROBOT_FRAMEWORK`. Le contrat REST
projet ajoute `testEngine` aux réponses et aux demandes de création/modification.
Les routes existantes restent inchangées.

- POST sans moteur ou avec `null` : défaut `ROBOT_FRAMEWORK`, pour conserver les
  appels des anciens clients.
- POST avec `ROBOT_FRAMEWORK` : création et persistance de cette valeur.
- POST avec un autre identifiant, une casse différente ou une chaîne vide :
  HTTP **400**, `PROJECT_TEST_ENGINE_UNSUPPORTED`, champ `testEngine`.
- PUT sans moteur ou avec `null` : conservation de la valeur existante.
- PUT avec la même valeur : modification administrative autorisée, moteur inchangé.
- PUT avec une autre valeur : HTTP **409**, `PROJECT_TEST_ENGINE_IMMUTABLE`, champ
  `testEngine`, avant toute écriture administrative.

Les validations habituelles et PROJECT_ACCESS sont conservés, ainsi que les
permissions V17, le jeton administratif et l'attribution transactionnelle à la
création. Le repository ne met jamais à jour le moteur dans sa méthode UPDATE.
La révision administrative et la version de configuration Robot restent distinctes.

Angular centralise les valeurs et libellés dans `SUPPORTED_TEST_ENGINES` et
`DEFAULT_TEST_ENGINE`. La propriété est optionnelle dans son modèle de lecture
pour accepter une ancienne réponse API pendant la transition ; une absence vaut
Robot Framework. Les nouvelles requêtes envoient explicitement le moteur. Une
valeur inconnue retournée par un serveur ne devient pas une nouvelle option de
création ; son libellé technique reste visible pour diagnostic.

## Migration additive V18

Fichier :
`EduPilot-ai/src/main/resources/db/test-platform/V18__add_immutable_project_test_engine.sql`.

1. Ajout de `edupilot_test.test_project.test_engine VARCHAR(40) NOT NULL DEFAULT
   'ROBOT_FRAMEWORK'` : tous les projets existants sont lisibles avec Robot Framework,
   sans modifier leurs autres colonnes.
2. Contrainte `ck_test_project_supported_engine` : seul `ROBOT_FRAMEWORK` est accepté.
3. Fonction `prevent_project_test_engine_change` et trigger
   `trg_test_project_engine_immutable`, avant UPDATE de la colonne : toute variation
   est refusée, même en dehors du service Java. Réécrire la même valeur est permis.

Aucune table de scénarios, provenance, certification, ressource, publication,
exécution ou permission n'est modifiée. Aucune suppression ni nouveau cycle de vie.
Les migrations existantes, dont V16 et V17, sont inchangées.

## Impacts sur l'architecture

Il s'agit d'un attribut durable d'identité du projet. L'application continue de
fonctionner intégralement avec Robot Framework ; aucun routage multi-moteur ou
changement des mécanismes d'admission actuels n'est introduit.

Une future prise en charge de Playwright devra ajouter explicitement un identifiant
stable, son générateur, ses catalogues/contrats, ses admissions, son exécuteur, ses
rapports et ses tests. Elle devra également étendre la contrainte SQL via une
**nouvelle** migration additive et la liste des moteurs proposés. Ajouter seulement
une option dans Angular ne suffira pas. L'immuabilité des projets existants devra
rester respectée. Aucun droit ou contrôle V4/D6/V11/V17 n'est assoupli ici.

La migration V18 est nécessaire avant d'employer le nouveau repository Java.
L'ajout est compatible avec les INSERT SQL historiques qui omettent la colonne.
La migration ne change ni `configuration_version`, ni `project_revision`, ni
`robot_configured` et ne nécessite pas de nouvelle certification V4.

## Fichiers de cette intervention

Backend — `EduPilot-ai/src/main/java/com/scholarmba/ai/project/` :

- `model/TestEngine.java` — nouveau, identifiant stable et valeur par défaut.
- `model/ProjectTestEngineException.java` — nouveau, refus métier ciblés.
- `model/TestProject.java` — moteur dans le modèle et constructeur interne compatible.
- `dto/ProjectRequest.java` — propriété additive, compatibilité des appels existants.
- `dto/ProjectResponse.java` — moteur réellement persisté dans les réponses.
- `repository/TestProjectRepository.java` — lecture et insertion du moteur.
- `service/TestProjectService.java` — défaut, moteurs pris en charge, immutabilité.
- `controller/TestProjectExceptionHandler.java` — erreurs structurées liées au champ.

Migration : fichier V18 indiqué ci-dessus.

Tests backend — `EduPilot-ai/src/test/java/com/scholarmba/ai/project/` :

- `repository/TestEnginePostgresIntegrationTest.java` — nouveau, migration V17→V18,
  persistance, nouveaux clients/anciens payloads, erreurs REST et protections SQL.
- `service/TestProjectServiceTest.java` — défaut, moteur explicite et refus avant écriture.
- `security/CreatorPermissionsPostgresIntegrationTest.java` — comparaison des colonnes
  historiques qui exclut la nouvelle colonne, testée séparément dans V18.
- `repository/ProjectRevisionPostgresIntegrationTest.java` — vérifie d'abord la
  migration V14 puis installe le schéma courant avant d'employer le repository
  courant ; la logique de révisions et les assertions historiques sont conservées.

Angular — `EduPilot-test-web/src/app/` :

- `app.component.ts` — libellé du menu.
- `core/models/project.models.ts` — type, valeurs prises en charge et libellés.
- `core/services/test-project.service.ts` — moteur dans le JSON normalisé.
- `features/projects/projects.component.ts` — sélection à la création et lecture seule.
- `features/scenario-workbench/scenario-workbench.spec-runner.ts` — attente du menu.
- `shared/ui/ui.spec-runner.ts` — menu, sélection, payload et lecture seule.

Documentation : ce rapport. Les changements préexistants dans l'espace de travail
sont conservés et ne font pas partie de cette liste.

## Tests et compilation

Exécution depuis des copies des sources actuelles sous `/tmp/edupilot-v17/check`,
avec Java 21 et les dépendances Angular Linux existantes. Aucun changement du
`node_modules` Windows. PostgreSQL natif isolé, port explicitement imposé 55479,
bases neuves à noms aléatoires ; aucune connexion à P3.7. Le serveur temporaire est
arrêté après vérification. Aucun conteneur, déploiement ou test Robot lancé.

Commande backend, depuis `EduPilot-ai` :

```bash
mvn -Dtest=TestProjectServiceTest,TestProjectControllerTest,TestEnginePostgresIntegrationTest,CreatorPermissionsPostgresIntegrationTest,CreatorProjectPermissionsTest,DeletionPostgresIntegrationTest,AdminMutationFilterTest,LocalDraftSecurityTest,RobotScenarioGenerationServiceTest,RobotPlanPreviewServiceTest,DraftScenarioCreationServiceTest,LogicalDesignWorkflowTest,ScenarioPreparationServiceTest,ScenarioPublicationServiceTest,VersionedRobotExecutionServiceTest -Dedupilot.deletion.scratch-port=55479 test
```

Résultat : **273 tests réussis, 0 échec, 0 erreur, 0 ignoré**.

Parmi eux : six tests PostgreSQL du moteur, trois nouveaux tests de service,
permissions V17, suppression transactionnelle, génération IA avec Ollama simulé,
création DRAFT, conception structurée, validation, préparation, publication et
exécution avec clients doublés. Les tests SQL vérifient que V18 reprend les
colonnes des projets existants sans changement, que les lecteurs indépendants
retrouvent le moteur, que les moteurs non pris en charge sont refusés et que les
mises à jour administratives préservent moteur/configuration Robot.

La suite historique `ProjectRevisionPostgresIntegrationTest`, qui nécessite
Testcontainers, a été compilée avec les autres tests mais n'a pas été exécutée.
Les suites SQL natives de cette intervention et de suppression/permissions ont
été exécutées ; elles ne nécessitent pas Docker.

Commandes frontend, depuis `EduPilot-test-web` :

| Commande | Résultat |
|---|---|
| `npm run test:ui` | 150 réussis, 0 échec |
| `npm run test:workbench` | 108 réussis, 1 test préexistant ignoré, 0 échec |
| `npm run test:contracts` | 132 réussis, 0 échec |
| `npm run build` | Réussi, avertissements existants de fichiers TypeScript inutilisés |
| `git diff --check -- EduPilot-ai EduPilot-test-web` | Réussi |

Les tests de forme UI utilisent JSDOM. Une validation visuelle dans le navigateur
P3.7 reste nécessaire. Les tests doublés ne prouvent pas le fonctionnement réel
d'Ollama ou du Runner. Aucun nouveau moteur n'a été implémenté ou exercé.

## Déploiement local P3.7 — commandes à exécuter par l'opérateur

Aucune commande de déploiement n'a été exécutée. Depuis la racine, conserver le
nom du projet Compose, l'environnement et les overlays utilisés actuellement.
L'exemple suivant reprend les paramètres P3.7 déjà documentés. Ne pas employer
`down -v`, de réinitialisation de base, de `flyway clean` ou de correction SQL manuelle.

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

Vérifier que Flyway a appliqué V18 sans erreur et que `ai` est prêt avant de
continuer :

```powershell
docker compose @compose up -d --no-deps test-web
if ($LASTEXITCODE -ne 0) { throw 'Démarrage test-web échoué.' }
docker compose @compose logs --tail 50 test-web
```

V18 sera appliquée automatiquement par le Flyway existant au démarrage de `ai`.
Il n'y a aucun rattachement administratif ou modification de permissions à faire.
Conserver tout overlay supplémentaire utilisé pour Ollama/Runner : cette
intervention ne modifie pas leurs paramètres.

Validation navigateur : vérifier le menu Catalogues et la route inchangée, le
moteur d'un projet existant, puis la liste unique Robot Framework dans un nouveau
projet de validation autorisé. Contrôler `testEngine` dans la réponse POST/GET,
recharger la page, puis vérifier lecture seule et édition des autres champs.
Confirmer l'accès aux scénarios et catalogues existants, aux previews IA/D6 et aux
preuves/historiques, sans lancer d'exécution Robot ni supprimer de données.

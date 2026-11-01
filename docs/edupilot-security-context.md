# Contexte de sécurité EduPilot

Le Compose IT conserve une seule identité simulée **serveur**, les six permissions
V17, les droits persistés par projet et la liste explicite d'opérations locales.
Aucune migration, clé, donnée existante ou règle D6/V4/V11 n'est modifiée.

## Architecture et audit

- `CurrentActorProvider` et `ProjectAuthorizationService` sont les interfaces
  existantes réutilisées. `LocalDraftSecurity` reste leur adaptateur local, limité
  au profil `local` (éventuellement `test`) et activé explicitement. Les droits
  persistés restent bornés par les permissions configurées pour cet acteur.
- `EduPilotSecurityContext` projette ces interfaces en identité, mode, projet,
  rôles, permissions et actions effectives. Aucun rôle administrateur n'est
  inventé ; l'adaptateur actuel ne fournit aucun rôle.
- `LocalProjectWebSecurity` applique le contexte sur la route résolue par Spring.
  `AdminMutationFilter` conserve la compatibilité des outils historiques et des
  environnements non concernés. En IT explicite, un jeton technique ne peut pas
  remplacer une permission utilisateur ou une opération locale autorisée.
- Les services métier continuent leurs vérifications d'état, provenance, hash,
  certification, signature et idempotence. Un droit de suppression ne rend pas
  supprimable une version validée/publiée ou protégée par son historique.
- Le contexte partagé utilise les mêmes interfaces dans la façade de permissions
  des services ; il ne réutilise pas les attributions de l'identité locale.

L'audit a retrouvé la suppression de la saisie du jeton déjà implémentée dans
`TestProjectService`, mais des appels UI continuaient à demander ce jeton vide.
Les composants ne le demandent plus ; les services de suppression et catalogue
n'envoient plus d'en-tête technique. Les options de transport explicites des API
historiques et le getter vide sont conservés pour compatibilité source, sans
appel de ce getter depuis les fonctionnalités Angular.

`IT_EDUPILOT_ADMIN_TOKEN` reste un secret d'exploitation serveur du Compose ;
`EDUPILOT_ADMIN_TOKEN` n'est ni retourné au navigateur, ni injecté par Nginx.
Les anciens stockages de jeton sont effacés sans lecture, comme auparavant.

## Autorisations locales et affichage

`GET /api/security/me?projectId=<uuid>` retourne uniquement les champs publics :
`userId`, `authenticationMode`, `projectId`, `roles`, `permissions`, `actions`,
`canCreateProject`. Sans projet, aucun droit de projet n'est retourné. Un projet
non autorisé produit un 403. La réponse est `Cache-Control: no-store`.
Les projets accessibles restent fournis par la liste de projets filtrée côté
serveur ; leur sélection dans Angular n'accorde aucun droit.

| Actions UI | Permission V17 | Opération locale supplémentaire |
|---|---|---|
| Lecture projet, catalogue, scénarios, résultats | `PROJECT_ACCESS` | — |
| Preview IA/D6 et création DRAFT | `CREATE_DRAFT` | — |
| Modification par nouvelle version | `CREATE_DRAFT` | `MANAGE_PROJECT` pour l'éditeur historique |
| Suppression DRAFT | `CREATE_DRAFT` | `DELETE_DRAFT` |
| Archivage | `CREATE_DRAFT` | `ARCHIVE_SCENARIO` |
| Validation métier | `VALIDATE_SCENARIO` | — |
| Préparation de source | `PREPARE_ROBOT_SOURCE` | `PREPARE_ROBOT_SOURCE` |
| Publication | `PUBLISH_SCENARIO` | `PUBLISH_SCENARIO` |
| Exécution, refresh, replay | `EXECUTE_SCENARIO` | `EXECUTE_SCENARIO` |
| Administration de projet | `CREATE_DRAFT` | `MANAGE_PROJECT` |
| Administration du catalogue | `PROJECT_ACCESS` | `MANAGE_CATALOG` |

Cette projection conserve les permissions V17 existantes : elle n'ajoute pas de
colonnes ni d'attributions rétroactives. `MANAGE_CATALOG` est une autorisation
locale explicite ajoutée au Compose IT pour les opérations déjà existantes ;
elle n'active ni certification ni Runner et ne rend pas le catalogue admissible.
La création d'un projet conserve ses prérequis d'identité et ses attributions
transactionnelles existantes. Les opérations inconnues sont refusées.

Angular charge les autorisations au changement de projet, annule les lectures
périmées et masque les actions non autorisées. Les règles `disabled` liées au
cycle de vie restent indépendantes. Les 401/403 des opérations retirent les droits
affichés concernés et conservent l'erreur originale. Un bandeau permet une
relecture explicite. Aucune validation, publication ou exécution n'est implicite.

## Raccordement partagé ultérieur

Fournir des beans `@Primary` implémentant les interfaces existantes :

1. `CurrentActorProvider.currentActor()` vérifie l'identité dans un contexte
   serveur authentifié et retourne une origine `AUTHENTICATED`. Il refuse une
   requête sans identité vérifiée. `roles()` expose seulement les rôles utiles.
2. `ProjectAuthorizationService.require()` résout les permissions **du projet**
   pour cet acteur. `allowsOperation()` et `allowsProjectCreation()` doivent
   accorder explicitement les capacités administratives ; leurs valeurs par
   défaut sont `false`.
3. Le futur adaptateur valide les jetons/session côté serveur (émetteur, audience,
   expiration, etc.). Un simple en-tête envoyé par le navigateur ne constitue
   jamais une identité. Les en-têtes client d'identité sont déjà refusés par les
   routes projet. Aucun JWT/serveur OIDC n'est implémenté par cette modification.

Conserver `edupilot.security.shared.required=true` et le mock local désactivé.
`SharedSecurityStartupCheck` refuse toujours le démarrage avec les adaptateurs
locaux. Le mock local refuse aussi une configuration mixte `shared.required`.
Le contexte refuse une identité simulée/null en mode partagé. Le jeton technique
ne remplace pas l'authentification de l'utilisateur dans ce mode.
Les manifestes Kustomize, leurs blocages, le stockage Robot partagé et les secrets
restent inchangés. Aucun déploiement sur cluster n'est effectué.

## Reprise Windows

Le daemon du sandbox n'héberge aucun conteneur IT ; le contenu des images exécutées
sur Docker Desktop Windows n'a donc pas pu être vérifié. AI et test-web doivent
intégrer ces sources. Utiliser le point d'entrée existant ; le cache Docker évite
les reconstructions des couches inchangées :

```powershell
.\integration\EduPilot.ps1 -Command Update
.\integration\EduPilot.ps1 -Command Verify
.\integration\EduPilot.ps1 -Command Verify -Functional
```

Contrôle sans secret, via le proxy Angular :

```powershell
Invoke-RestMethod 'http://127.0.0.1:14300/api/security/me?projectId=00000000-0000-0000-0000-000000000001' |
    Select-Object userId, authenticationMode, projectId, permissions, actions
```

Dans `/scenarios`, créer **un nouveau DRAFT dédié**, nommé par exemple
`SECURITY-NR-<date-heure>`, vérifier ses identifiants dans la réponse de création,
puis supprimer uniquement ce DRAFT en confirmant son nom exact. Aucun jeton ne
doit être saisi. Conserver `P41 - Vérification liste élèves`, `afficher page des
élèves`, `IT lifecycle` et tous les autres scénarios existants. Ne pas valider ou
publier le DRAFT destiné au test de suppression.

La recette réelle Angular/IT Windows reste à effectuer. Les previews IA avec
Ollama simulé ne constituent pas une nouvelle validation réelle de `gemma2:2b`.

## Vérifications exécutées

| Suite | Réussis | Échecs / erreurs | Ignorés |
|---|---:|---:|---:|
| Java ciblé : sécurité, IA simulée, D6, V4, cycle de vie | 397 | 0 | 0 |
| PostgreSQL jetable + REST suppression/permissions | 87 | 0 | 0 |
| Angular complet, dont les 14 nouveaux tests de sécurité | 655 | 0 | 1 |
| Configuration Compose/sécurité/Kustomize | 34 | 0 | 0 |
| PowerShell : secrets / cycle de vie / contrats preview-sécurité | 15 + 12 + 24 | 0 | 0 |

Total Java : **484 tests réussis**. Build Angular réussi ; avertissements de
fichiers TypeScript inutilisés conservés. Le test Angular préexistant ignoré est
« Workflow Center garde l’IA par défaut et permet le mode déterministe sans
mutation automatique » (sélecteur vide, `project-a` attendu). Aucun test n'a été
désactivé par cette intervention.

Les nouvelles vérifications couvrent : refus sans identité, mauvais projet,
permission absente, opération locale absente même avec un jeton technique,
protection des états métier, absence de jeton dans les requêtes de l'UI,
changement de projet et réponses périmées, 401/403 et corps incohérents. Le test
PostgreSQL supprime un DRAFT dédié sans jeton, conserve un second scénario et
vérifie le refus après révocation du droit persisté. La base est créée dans un
cluster temporaire sur loopback puis ce cluster est arrêté, sans volume Docker.

Les suites métier Angular utilisent une identité/autorisation de fixture
explicitement accordée ; les 14 tests dédiés utilisent le vrai service Angular
avec HTTP simulé. Les assertions de transport ont été adaptées pour exiger
l'**absence** d'en-tête technique ; les assertions métier ont été conservées.
Les premières relances ont trouvé des erreurs de fixtures, de typage et d'attentes
sur les anciens en-têtes ; elles ont été corrigées avant les résultats ci-dessus.

Commandes réellement exécutées dans des copies temporaires des sources, hors
configuration Spring locale personnelle (JDK 21, Maven 3.9.11, dépendances Angular
Linux ; ne pas réutiliser `node_modules` Windows dans Linux) :

```bash
JAVA_HOME=/tmp/edupilot-jdk21/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -o -f /tmp/edupilot-security-ai/pom.xml -Dedupilot.dev.design-config=/d/dev/IA/EduPilot-project/integration/dev-design.properties -Dtest=EduPilotSecurityContextTest,LocalOperationAuthorizationTest,CreatorProjectPermissionsTest,AdminMutationFilterTest,SharedSecurityStartupCheckTest,LocalDraftSecurityTest,ProjectAccessGuardTest,DeterministicSigningStartupCheckTest,LocalCatalogMaintenanceTest,DeterministicPreviewConfigurationTest,DeterministicPreviewServiceTest,DeterministicPreviewSemanticValidatorTest,LogicalDesignWorkflowTest,CertifiedCatalogEligibilityServiceTest,CertificationVerifierTest,RobotCatalogCertificationServiceTest,LocalDemoCatalogPreparationServiceTest,TestSpecificationAnalysisServiceTest,BusinessRequirementCoverageTest,BusinessToRobotMappingServiceTest,DeterministicRobotPlanAssemblerTest,RobotPlanPreviewServiceTest,RobotPlanPreviewAnalysisContractTest,RobotPlanPreviewControllerTest,DraftScenarioCreationServiceTest,CapturedOllamaRobotNameReplayTest,RobotScenarioManagementServiceTest,ScenarioBusinessValidationServiceTest,ScenarioSourcePreparationServiceTest,ScenarioPublicationServiceTest,VersionedRobotExecutionServiceTest test
```

Dans le processus d'essai PostgreSQL, avec `JAVA_HOME` ci-dessus et un serveur
**nouvellement initialisé**, exclusivement jetable sur le port 55479 :

```bash
/tmp/apache-maven-3.9.11/bin/mvn -o -f /tmp/edupilot-security-ai/pom.xml -Dedupilot.dev.design-config=/d/dev/IA/EduPilot-project/integration/dev-design.properties -Dedupilot.deletion.scratch-port=55479 -Dtest=CreatorPermissionsPostgresIntegrationTest,DeletionPostgresIntegrationTest,DeletionControllerTest test
```

Dans `/tmp/edupilot-security-web` : `npm run test:unit`, puis validation finale
`npm run test:security` (inclut la compilation stricte des templates) et
`npm run build`. Depuis le dépôt :

```bash
python3 integration/test_dev_config.py
python3 integration/test_security_context.py
KUSTOMIZE=/tmp/kustomize python3 integration/test_operations.py
/tmp/edupilot-powershell/pwsh -NoProfile -File integration/Test-EduPilotOperations.ps1
/tmp/edupilot-powershell/pwsh -NoProfile -File integration/Test-EduPilotLifecycle.ps1
/tmp/edupilot-powershell/pwsh -NoProfile -File integration/Test-EduPilotDev.ps1 -SelfTest
```

Ces scripts PowerShell ont été exécutés sous PowerShell 7.4 Linux. Les frontières
Docker/HTTP du cycle de vie sont simulées. `Verify` contrôle désormais également
le contrat du contexte via le proxy Angular, afin de refuser une combinaison
d'images AI/test-web incompatible. Windows PowerShell 5.1, les images IT Windows,
la session navigateur et Ollama réel restent à valider avec les commandes de
reprise ci-dessus. Aucune capture d'écran d'une session réelle n'est disponible.

## Fichiers concernés par cette intervention

- Java, `EduPilot-ai/src/main/java/com/scholarmba/ai/project/security/` :
  `CurrentActorProvider.java`, `ProjectAuthorizationService.java`,
  `LocalDraftSecurity.java`, `LocalOperationAuthorization.java`,
  `LocalProjectPermissionService.java`, `LocalProjectWebSecurity.java`,
  `AdminMutationFilter.java`, `EduPilotSecurityContext.java`,
  `SecurityContextController.java`.
- Tests Java, même package sous `src/test/java/` :
  `EduPilotSecurityContextTest.java`, `CreatorPermissionsPostgresIntegrationTest.java`.
- Angular, `EduPilot-test-web/src/` : `main.ts`, `app/app.component.ts` ;
  `app/core/services/{security-context.service,security-failure.interceptor,project-robot-catalog.service}.ts` ;
  `app/shared/ui/{security-action.directive,deletion.service,delete-icon.component,delete-action.component}.ts`.
- Composants Angular sous `src/app/features/` :
  `scenario-workbench/{scenario-workbench,deterministic-scenario-form,preview-draft}.component.ts`,
  `scenario-library/{business-review,scenario-publication,scenario-library}.component.ts`,
  `versioned-executions/{version-execution-panel,execution-detail}.component.ts`,
  `versioned-executions/execution-tracking.service.ts`, `projects/projects.component.ts`,
  `robot-catalog/robot-catalog.component.ts`, `scenarios/scenario-archive-action.component.ts`.
- Tests Angular : `core/services/security-context.spec-runner.ts`,
  `core/testing/security-context.fixture.ts`, `core/models/robot-catalog.spec-runner.ts`,
  `shared/ui/ui.spec-runner.ts` et les sept suites existantes des dossiers
  `scenario-workbench`, `scenario-library`, `versioned-executions`, `robot-catalog`.
- Configuration Angular : `package.json`, `tsconfig.app.json`,
  `tsconfig.security-tests.json`, `nginx.conf`, `proxy.local.json`.
- IT : `docker-compose.dev.yml`, `integration/dev-test-web.nginx.conf`,
  `integration/Test-EduPilotDev.ps1`, `integration/Test-EduPilotLifecycle.ps1`,
  `integration/test_dev_config.py`, `integration/test_security_context.py`.
- Documentation : ce document et son lien dans `docs/edupilot-operations.md`.

Les fichiers P3.7/Lab, les manifestes Kubernetes, les migrations Flyway, les moteurs,
le Runner et les secrets existants sont laissés intacts.

Le contrôle des espaces est propre sur les fichiers de cette intervention.
`git diff --check` global signale une ligne vide préexistante à la fin de
`docker-compose.p37.e2e.yml`, laissé intact.

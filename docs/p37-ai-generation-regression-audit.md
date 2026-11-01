# P3.7 — Audit de non-régression de la génération IA après V19

Audit du 30 octobre 2026, réalisé sur les sources de l'espace de travail.
Les constats décrivent ces sources et les fichiers de configuration disponibles,
pas l'état effectif des conteneurs déployés.

## Périmètre et lecture des résultats

Cette phase comprend l'inspection statique, des tests avec Ollama simulé et une
persistance PostgreSQL de test isolée. Aucun appel réel à Ollama, aucune exécution
Robot (même en dry-run), aucun déploiement et aucune connexion aux données P3.7.
Seuls ce rapport et trois fichiers de tests sont modifiés ; aucun code applicatif,
fichier de configuration ou migration Flyway n'est modifié.

**Un succès avec Ollama simulé ne valide ni le modèle réellement installé, ni sa
qualité, ni un parcours de bout en bout dans P3.7.** Les vérifications manuelles
ci-dessous restent à effectuer après autorisation de leur phase respective.

## 1. Cartographie : trois parcours à distinguer

| Parcours | Interface / entrée | Pipeline et résultat |
|---|---|---|
| IA historique directe | `RobotScenarioService`, POST `/api/robot-scenarios/generate` | `RobotScenarioController` → contexte projet/environnement → `RobotScenarioGenerationService` → prompt Robot → Ollama → parser/validateur → fichier Robot stocké. Aucun parent/version DRAFT créé par ce service. |
| IA du formulaire actuel | `/scenarios`, `ScenarioWorkflowCenterComponent`, mode AI par défaut → `ScenarioWorkbenchComponent` / `ScenarioWorkbenchSession` | POST `/api/test-projects/{projectId}/test-specifications/previews` → compréhension IA → mapping serveur → assemblage → preview persistée. Une seconde action explicite crée le DRAFT via `/scenarios/from-preview`. |
| D6 structuré | Même écran, choix explicite « Déterministe sans IA » → `DeterministicScenarioFormComponent` | Découverte `/deterministic-capabilities`, POST `/deterministic-previews`, puis `/scenarios/from-deterministic-preview`. Mapping et preuves déterministes ; aucun appel à Ollama. |

### IA historique directe

`TestProjectService.resolveContext(..., true)` vérifie le projet actif,
l'environnement associé et la configuration Robot ; le contrôle local de création
est conservé. `ProjectRobotCatalogService.loadRequiredForGeneration` fournit le
catalogue admissible du projet.

`RobotScenarioPromptBuilder.build` inclut le besoin métier et le contrat du
catalogue ; `buildCorrection` inclut l'échec de parsing/validation. Le modèle
retourne un plan JSON, pas un programme libre. `RobotPlanParser` et
`RobotPlanValidator` vérifient sa structure, les keywords et signatures autorisés ;
le service contrôle aussi les routes métier explicites. Au maximum deux appels
sont autorisés : proposition puis correction. Une erreur de transport n'est pas
une demande de correction automatique.

`RobotFileGenerator` produit les sections Settings/Test Cases, les imports
Resource et le setup/teardown du profil. `RobotSuiteStorage.publish` stocke le
fichier. Le champ `published` de ce résultat historique **ne constitue pas une
publication métier V11** et ne prouve pas la création d'un DRAFT persistant.

### IA actuellement présentée dans Angular

`RobotPlanPreviewApiService.createCoherentPreview` appelle uniquement
`/test-specifications/previews` avec `businessRequest` et le jeton administratif
local selon les options de requête. Il refuse les réponses incohérentes, sans
appel de secours à `/analyze` ou à D6.

`RobotPlanPreviewController` autorise l'opération avant l'appel au modèle, puis
appelle `TestSpecificationAnalysisService.analyzeWithEvidence` :

1. Charge le catalogue physiquement admissible via `loadRequiredForGeneration`.
2. Récupère le contexte métier RAG uniquement si explicitement activé.
3. Construit le prompt avec `BusinessUnderstandingPromptBuilder`.
4. Appelle `OllamaClient.generateJson` une fois pour obtenir une compréhension
   métier JSON : intention, actions, données et assertions.
5. Normalise les fences et certaines chaînes en tableaux, refuse les structures
   incompatibles, ignore les propositions de keywords Robot héritées du modèle.
6. Valide la compréhension avec `BusinessUnderstandingValidator` ; effectue le
   mapping avec `BusinessToRobotMappingService`, puis l'assemblage via
   `DeterministicRobotPlanAssembler`.

Le nom « Deterministic » de cet assembleur partagé ne signifie pas que le besoin
IA a été redirigé vers le parcours D6 sans modèle. Le choix des keywords est
contrôlé par le serveur dans les deux parcours.

`RobotPlanPreviewService.store` revérifie V4 après l'appel potentiellement long,
puis persiste la preview, ses empreintes et son expiration (10 minutes par défaut).
Une compréhension incomplète ou un mapping refusé ne crée pas de DRAFT.

`DraftScenarioCreationService.create`, appelé par POST
`/api/test-projects/{projectId}/scenarios/from-preview`, vérifie l'identité,
PROJECT_ACCESS/CREATE_DRAFT, le projet, la preuve, l'expiration et le catalogue.
Il crée transactionnellement parent + V1 DRAFT + provenance + consommation de la
preview. La source Robot et sa publication ne sont pas créées à cette étape.
Le reçu serveur déclenche l'actualisation Angular ; le formulaire ne fabrique pas
un succès avant cette réponse.

Une route séparée `/api/test-projects/{projectId}/test-specifications/analyze`
retourne une analyse seule. Elle n'est pas un secours implicite du formulaire.

### D6 et composants communs

D6 utilise `DeterministicPreviewController` / `DeterministicPreviewService`,
`DeterministicScenarioMappingService`, puis les services de création déterministe.
Les nouvelles versions structurées passent par
`/scenarios/{scenarioId}/versions/from-deterministic-preview`.

Les previews structurées récentes utilisent le catalogue logique de conception,
un snapshot schemaVersion 2 et une preuve HMAC. Les previews IA utilisent
`PreviewEvidence` schemaVersion 1 et les exigences physiques V4. Une admissibilité
D6 ne démontre donc pas l'admissibilité IA d'un nouveau projet.

Les deux parcours partagent catalogues, capacités, assembleur, stockage des plans,
contrôles de contexte, permissions, persistance, préparation/publication/exécution
et cycle de suppression/archivage. `ScenarioProvenanceService` distingue les preuves
via leur format et `generationMode`. Sa valeur interne `Kind.DETERMINISTIC` couvre
aussi une preuve IA vérifiée portant `generationMode="AI"` : elle ne suffit pas à
classifier le parcours comme une génération sans IA.

## 2. Persistance, provenance et protections récentes

Tables pertinentes dans `edupilot_test` :

- `test_project`, `test_engine` : identité du projet, moteur V18 et référentiel V19.
- `test_project_actor_permission` : droits locaux persistants V17.
- `test_robot_scenario`, `test_robot_scenario_version` : parent ACTIVE/ARCHIVED,
  versions et compteur V16.
- `test_robot_plan_preview` : preuve, expiration, hash de commande et consommation
  associée à un parent/version ; `test_robot_scenario_provenance` référence version
  et preview avec contexte projet.
- `test_robot_business_validation`, `test_robot_source_preparation` : audits
  immuables et preuves de validation/préparation.
- `test_robot_publication_operation`, `test_robot_execution` et rapports associés :
  publication durable et preuves d'exécution.
- `test_robot_scenario_version_lineage` : filiation V15, clés étrangères et trigger
  de protection ; `test_project_robot_resource_certification` : certification V4.

Les FK composites et vérifications de hash/identité lient les preuves au bon
projet, scénario et version. Aucun trigger ou contrainte n'a été désactivé.

| Interaction | Constat du code et couverture |
|---|---|
| V18/V19 et génération Robot | L'enum, la contrainte V18, la FK V19 et la validation de création ne permettent aujourd'hui que `ROBOT_FRAMEWORK`. Les nouveaux projets et anciens projets restent lisibles. Le nouveau test relie un projet créé via V19 à l'analyse IA, la preview et au DRAFT. |
| Référentiel actif | L'activation concerne la disponibilité à la création. Désactiver une entrée ne réécrit pas les projets existants et n'arrête pas leur exécution. Une ligne inconnue active n'est pas une implémentation de moteur. |
| DRAFT IA non validé | `DeletionService` autorise le nettoyage si aucune dépendance protégée indépendante ne l'interdit. La simple référence à un catalogue certifié ne bloque pas la suppression du brouillon. |
| Nettoyage et idempotence | Provenance → preview consommée exclusive → version(s) → parent si demandé, dans la même transaction. Le même retry rend le reçu existant pendant la vie du DRAFT. Après suppression, l'ancien previewId donne `PREVIEW_NOT_FOUND` ; une nouvelle preview peut créer un nouveau DRAFT. |
| Validation historique | Recherche des audits persistants du parent, indépendamment du statut courant ; une validation passée protège toutes ses versions. Aucune suppression d'audit ou de rapport. |
| V15 / préparation / publication / exécution | Dépendances bloquantes conservées, même pour une version DRAFT. Rollback et concurrence couverts par les tests SQL. |
| Archivage | Nouvelle version, validation, préparation, publication, exécution et rejeu refusés. Les lectures et travaux déjà admis sont préservés. Les parcours historiques de publication/exécution possèdent également des gardes. |
| Permissions | Autorisation avant modèle ; identité serveur, jeton administratif et PROJECT_ACCESS conservés. Les droits V17 restent bornés par la configuration locale et persistants entre instances. Aucun droit global ajouté. |

Les services de génération ne possèdent pas encore un dispatch multi-moteurs ni
une garde explicite `testEngine` à chaque admission. Cela est compatible avec
l'unique moteur possible aujourd'hui, mais devra être traité **avant** d'autoriser
un deuxième moteur ; le référentiel V19 seul ne fournit pas ce dispatch.

## 3. Ollama et configuration P3.7 : contrôle statique

| Source | Configuration constatée |
|---|---|
| `application.yml` | `ollama.api-url=${OLLAMA_API_URL:http://localhost:11434/api/generate}`, modèle `${OLLAMA_MODEL:gemma2:2b}` |
| `application-local.yml` | Valeur locale `http://localhost:11434/api/generate`, sous réserve des surcharges Spring |
| `docker-compose.integration.yml` / variables Ollama de `.env.integration` | `IT_OLLAMA_API_URL=http://host.docker.internal:11434/api/generate`, `IT_OLLAMA_MODEL=gemma2:2b` |
| Overlay `docker-compose.p37.e2e.yml` | Profil Spring local ; URL Ollama remplacée par `http://p37-egress-sentinel:11434/api/generate` |
| `integration/p37-egress-sentinel.conf` | Le port 11434 retourne systématiquement HTTP 503 |
| `docker-compose.p37.permissions.yml` | Activation explicite des attributions locales V17 ; aucune surcharge Ollama |

**Si ces overlays sont chargés dans cet ordre sans surcharge ultérieure, la
génération IA est bloquée par la sentinelle.** Cette protection du banc D6 est
explicite ; il ne s'agit pas d'une régression déduite de V18/V19. Changer seulement
`IT_OLLAMA_API_URL` ne remplace pas l'URL littérale du dernier overlay.
Les conteneurs et variables effectives n'ont pas été interrogés : on ne peut pas
affirmer que le déploiement actuel utilise cette configuration exacte.

`RestTemplateOllamaClient` injecte URL et modèle depuis Spring, transmet
`model`, `prompt`, `stream=false`, `format=json`, `options.temperature=0`, puis
attend une enveloppe avec `response` textuel. Pas d'URL de déploiement codée dans
le client. Les logs habituels évitent prompts, réponses et secrets. La capture
de diagnostic est optionnelle et désactivée par défaut ; son activation déployée
n'a pas été vérifiée.

Le bean `AppConfig.restTemplate()` est un `new RestTemplate()` sans délai de
connexion/lecture explicite. La classification TIMEOUT est testée par exception
simulée ; elle ne prouve pas une borne réelle du temps d'attente. Les délais du
Robot Runner sont configurés séparément et ne s'appliquent pas à Ollama.

Nginx fixe `proxy_read_timeout 180s` pour `/api/robot-scenarios`, mais pas pour
`/api/test-projects`, utilisé par la preview actuelle. Cette dernière route dépend
de l'héritage (60 s en configuration Nginx standard). Le budget réellement déployé
et l'effet d'une annulation client restent à contrôler.

Dépendances nécessaires à une validation réelle : Ollama joignable et modèle
installé, PostgreSQL et migrations appliquées, identité/permissions locales et
jeton valide, catalogue/configuration du projet physiquement certifiés V4,
ressources et bindings cohérents. La preview n'a pas besoin de déclencher une
exécution Runner ; la certification et les opérations ultérieures possèdent
leurs propres dépendances et admissions.

### Erreurs jusqu'à Angular

| Situation | Réponse / affichage contrôlés |
|---|---|
| Transport/timeout/HTTP Ollama | `OllamaUnavailableException`, HTTP 502 `AI_SERVICE_UNAVAILABLE` |
| Enveloppe/JSON modèle invalide | HTTP 502 `AI_RESPONSE_INVALID` |
| Plan historique refusé après correction | HTTP 422 `ROBOT_PLAN_REJECTED` selon la validation ; JSON malformé traité séparément |
| Catalogue non admissible | HTTP 409 `PROJECT_ROBOT_CATALOG_UNAVAILABLE`, statut de certification conservé |
| Preview non assemblée | HTTP 409 avec diagnostics cohérents lorsqu'ils sont disponibles |
| Accès insuffisant | 401/403 conservés ; aucun repli de permission Angular |

Le handler preview utilise encore le message générique « Operation preview/DRAFT
refusee » pour les erreurs IA 502. Angular conserve le code et le message, sans
retry implicite. Le nouveau test vérifie précisément cette remontée, **pas une
amélioration du texte**. Le catch large de l'analyse peut aussi classifier une
erreur interne du pipeline comme une mauvaise réponse IA ; c'est un risque de
diagnostic, sans panne interne reproduite ici.

## 4. Tests automatisés exécutés

Les commandes ont été lancées dans des copies des sources sous
`/tmp/edupilot-v17/check`, avec Java 21/Maven et dépendances Angular Linux.
Le `node_modules` Windows du dépôt n'est pas modifié. Les suites SQL utilisent
PostgreSQL natif isolé, port 55479, bases neuves à noms aléatoires. Les migrations
existantes sont exécutées uniquement dans ces bases de test ; aucun fichier de
migration n'est changé et aucune migration n'est appliquée à P3.7.

Commande backend, depuis `EduPilot-ai` :

```bash
mvn -Dtest=RestTemplateOllamaClientTest,RobotScenarioGenerationServiceTest,RobotScenarioControllerTest,TestSpecificationAnalysisServiceTest,TestSpecificationExceptionHandlerTest,RobotPlanParserTest,RobotPlanValidatorTest,RobotFileGeneratorTest,ProjectRobotCatalogIsolationTest,RobotPlanPreviewServiceTest,RobotPlanPreviewControllerTest,RobotPlanPreviewAnalysisContractTest,DraftScenarioCreationServiceTest,DeletionPostgresIntegrationTest,ScenarioPreparationServiceTest,ScenarioPublicationServiceTest,RobotScenarioManagementServiceTest,DeterministicPreviewServiceTest,DeterministicPreviewProofVerifierTest,DeterministicPreviewSemanticValidatorTest,DeterministicDraftScenarioControllerTest,DeterministicDraftVersionCreationServiceTest,LogicalDesignWorkflowTest,CreatorPermissionsPostgresIntegrationTest,LocalDraftSecurityTest,ScenarioExecutionAdmissionServiceTest,VersionedRobotExecutionServiceTest,TestEnginePostgresIntegrationTest,TestProjectServiceTest,CreatorProjectPermissionsTest,ScenarioProvenanceServiceTest,BusinessUnderstandingValidatorTest,BusinessToRobotMappingServiceTest,DeterministicRobotPlanAssemblerTest,CertifiedCatalogEligibilityServiceTest,ProjectRobotCatalogServiceTest -Dedupilot.deletion.scratch-port=55479 test
```

| Classe backend | Tests réussis |
|---|---:|
| `RestTemplateOllamaClientTest` | 7 |
| `RobotScenarioGenerationServiceTest` | 16 |
| `RobotScenarioControllerTest` | 13 |
| `TestSpecificationAnalysisServiceTest` | 30 |
| `TestSpecificationExceptionHandlerTest` | 2 |
| `RobotPlanParserTest` | 9 |
| `RobotPlanValidatorTest` | 12 |
| `RobotFileGeneratorTest` | 2 |
| `ProjectRobotCatalogIsolationTest` | 3 |
| `RobotPlanPreviewServiceTest` | 6 |
| `RobotPlanPreviewControllerTest` | 7 |
| `RobotPlanPreviewAnalysisContractTest` | 18 |
| `DraftScenarioCreationServiceTest` | 21 |
| `DeletionPostgresIntegrationTest` | 37 |
| `ScenarioPreparationServiceTest` | 32 |
| `ScenarioPublicationServiceTest` | 19 |
| `RobotScenarioManagementServiceTest` | 8 |
| `DeterministicPreviewServiceTest` | 8 |
| `DeterministicPreviewProofVerifierTest` | 5 |
| `DeterministicPreviewSemanticValidatorTest` | 5 |
| `DeterministicDraftScenarioControllerTest` | 2 |
| `DeterministicDraftVersionCreationServiceTest` | 3 |
| `LogicalDesignWorkflowTest` | 23 |
| `CreatorPermissionsPostgresIntegrationTest` | 14 |
| `LocalDraftSecurityTest` | 16 |
| `ScenarioExecutionAdmissionServiceTest` | 5 |
| `VersionedRobotExecutionServiceTest` | 28 |
| `TestEnginePostgresIntegrationTest` | 8 |
| `TestProjectServiceTest` | 12 |
| `CreatorProjectPermissionsTest` | 14 |
| `ScenarioProvenanceServiceTest` | 29 |
| `BusinessUnderstandingValidatorTest` | 25 |
| `BusinessToRobotMappingServiceTest` | 19 |
| `DeterministicRobotPlanAssemblerTest` | 13 |
| `CertifiedCatalogEligibilityServiceTest` | 16 |
| `ProjectRobotCatalogServiceTest` | 10 |
| **Total** | **497** |

Aucun échec, erreur ou test ignoré dans ces classes. Les suites Testcontainers
hors sélection n’ont pas été lancées.

Commandes frontend, depuis `EduPilot-test-web` :

| Commande | Résultat |
|---|---|
| `npm run test:contracts` | 132 réussis |
| `npm run test:workbench` | 109 réussis, 1 ignoré préexistant |
| `npm run test:drafts` | 53 réussis |
| `npm run test:ui` | 154 réussis |
| `npm run build` | Réussi ; avertissements préexistants de fichiers TypeScript inutilisés |
| `git diff --check -- EduPilot-ai EduPilot-test-web docs/p37-ai-generation-regression-audit.md` | Réussi |

Total frontend : **448 réussis, aucun échec, 1 ignoré**. Les tests utilisent
JSDOM et des transports simulés ; le rendu navigateur et l’exécution réelle sont
hors de cette preuve.

Le test ignoré est « Workflow Center garde l’IA par défaut et permet le mode
déterministe sans mutation automatique », motif : « sélecteur de projet vide :
project-a attendu ». Le mode initial AI est confirmé statiquement et les formulaires
sont testés séparément ; cette composition précise reste non vérifiée.


### Compléments apportés uniquement aux tests

1. `EduPilot-ai/src/test/java/com/scholarmba/ai/cleanup/DeletionPostgresIntegrationTest.java` :
   nouveau test `v19RobotProjectSupportsSimulatedOllamaPreviewDraftGenerationAndCleanup`.
   Création réelle du projet via le référentiel V19, client HTTP Ollama réel avec
   `MockRestServiceServer` (aucun socket), vérification URL/modèle/prompt/JSON,
   analyse/mapping/assemblage réels, génération Robot en mémoire, stockage preview,
   DRAFT et provenance PostgreSQL, retry idempotent, nettoyage transactionnel et
   refus de l'ancien previewId. Catalogue/validation physique V4 et autorisation
   sont simulés dans ce test ; il ne certifie pas un nouveau projet vide.
2. `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/RobotPlanPreviewControllerTest.java` :
   deux tests supplémentaires pour les 502 indisponible/timeout et réponse invalide,
   sans appel de stockage preview ni création DRAFT après l'échec d'analyse.
3. `EduPilot-test-web/src/app/features/scenario-workbench/scenario-workbench.spec-runner.ts` :
   cas `AI_RESPONSE_INVALID` avec le message réellement renvoyé par le handler,
   vérification de l'alerte, du code et de l'absence de nouvelle requête.

Le nouveau test intégré ne traverse pas Angular/HTTP REST entrant. Les tests
contrôleur et Angular vérifient séparément ces frontières. Les suites V4,
permissions et publication couvrent séparément les contrôles simulés dans le
nouveau test.

## 5. Régressions, risques et corrections proposées

Les **497 tests backend** et les **448 tests frontend réussis** ne
reproduisent aucune régression dans le périmètre sélectionné. Un test frontend
préexistant reste ignoré. Il n’est pas possible de conclure à l’absence de régression
en conditions réelles, faute de validation Ollama/Angular/Runner déployés.

| Constat / limite | Proposition, sans modification applicative |
|---|---|
| Sentinelle 503 dans l'overlay P3.7 | Préparer une surcharge locale IA explicite, séparée du banc D6 sans sorties ; vérifier la configuration finale avant validation réelle. |
| Délais Ollama Java non bornés explicitement | Ajouter des propriétés de timeout dédiées et des tests d'attente HTTP lente ; ne pas réutiliser aveuglément les budgets du Runner. |
| Budgets Nginx différents entre anciennes/nouvelles routes | Harmoniser les budgets client/proxy/backend sur la base des temps réels du modèle, y compris au premier chargement. |
| Messages preview génériques et catch large | Distinguer indisponibilité IA, réponse invalide et panne interne, tout en conservant les codes et diagnostics non sensibles. |
| D6 logique admissible alors que IA physique V4 refusée | Afficher/documenter les deux admissibilités ; ne pas assouplir les certifications pour faire passer le test. |
| Test de composition de changement de mode ignoré | Diagnostiquer le test/temps de stabilisation du sélecteur et le rendu réel ; ne pas transformer cette absence de couverture en succès. |
| Pas de dispatch moteur hors Robot | Ajouter les admissions adaptées avant un futur second moteur ; aucun besoin de modifier le parcours Robot pendant cet audit. |
| Chaîne réelle absente | Valider ultérieurement Angular → backend → Ollama réel → DRAFT dans un environnement isolé autorisé. |

La qualité des réponses de `gemma2:2b`, sa disponibilité et sa conformité au prompt
ne sont pas établies par ces fixtures. Aucune cause de régression ne peut être
attribuée aux dernières évolutions sur la seule base des points statiques ci-dessus.

## 6. Procédure manuelle Angular + Ollama — non exécutée

À effectuer dans une phase distincte autorisée, avec des données de validation
isolées. Les étapes de création/validation/archivage écrivent des données : ne pas
les appliquer aux scénarios réels existants ni à P38 pendant cette phase.

1. Vérifier les overlays réellement utilisés, le profil Spring, l'URL finale et le
   modèle disponible. Ne pas imprimer les jetons. Confirmer que l'URL vise Ollama
   et non la sentinelle avant d'attendre une génération nominale. Si elle vise la
   sentinelle, constater un refus contrôlé, sans supposer un problème du modèle.
2. Ouvrir `/projects`, constater `ROBOT_FRAMEWORK` en lecture seule pour le projet
   de validation ; pour une création autorisée, contrôler le référentiel V19 et
   sa valeur par défaut. Un nouveau projet doit ensuite recevoir sa configuration
   et ses certifications via les parcours normaux avant génération IA.
3. Ouvrir `/scenarios`, sélectionner le projet autorisé et Nouveau scénario.
   Vérifier que « Génération avec IA » est sélectionné, sans POST automatique.
4. Saisir un besoin supporté par les capacités réellement certifiées, par exemple
   une navigation élèves et une vérification du titre exact. Dans Réseau, vérifier
   un seul POST `/test-specifications/previews` avec le bon UUID et `businessRequest`.
   Aucun appel `/deterministic-previews` ni `/analyze` de secours.
5. Vérifier chargement, compréhension, mapping, plan et traces. Une demande
   ambiguë/non mappable doit être refusée ou demander des précisions. Changer le
   texte/projet doit invalider l'ancien résultat ; aucune création automatique.
6. Sur une preview assemblée, créer explicitement le DRAFT. Vérifier POST
   `/scenarios/from-preview`, reçu serveur, affichage V1 DRAFT et provenance IA après
   rechargement. Ne pas assimiler ce DRAFT à une source préparée ou publiée.
7. Avec un brouillon jetable créé pour ce test et une autorisation spécifique de
   suppression : vérifier admissibilité, confirmation, disparition, nouvelle
   preview/recréation et refus de l'ancien previewId. Ne supprimer aucun existant.
8. Sur un autre scénario de validation, valider via le parcours métier normal.
   Constater la protection du parent, archiver avec confirmation, consulter ses
   preuves via Actifs/Archivés/Tous et vérifier le refus de nouvelles admissions.
9. Simuler 403, 502, 504 ou panne réseau avec des réponses interceptées côté test,
   sans arrêter Ollama : vérifier le code, l'absence de faux succès et de retry.

## 7. Procédure Robot Framework — non exécutée

Cette procédure appartient à une validation ultérieure explicitement autorisée.
Aucun `robot`, `--dryrun`, Runner ou test navigateur Robot n'a été exécuté ici.

1. Utiliser uniquement le scénario isolé validé et son catalogue physiquement
   certifié. Préparer la source avec le `validationId` et le hash serveur attendus ;
   vérifier le plan, les imports Resource, setup/teardown et signatures, sans
   modifier les ressources certifiées pour adapter le test.
2. Dans une copie isolée de l'arborescence attendue, avec les mêmes dépendances
   Robot/Browser et ressources certifiées, faire un dry-run autorisé du fichier
   préparé. Vérifier résolution des imports, keywords et arguments. Cela ne valide
   ni le navigateur réel ni l'application testée et ne remplace pas V4/V11.
3. Publier via l'API/UI normale V11, vérifier référence et SHA-256. Ne pas copier un
   fichier arbitraire dans le stockage pour contourner l'admission.
4. Déclencher l'exécution via le parcours versionné et le Runner prévu, vers une
   application de test isolée. Vérifier PROJECT_ACCESS/EXECUTE_SCENARIO,
   admissibilité technique, association projet/version et rapports log/report/output.
5. Contrôler consultation historique, rejeu seulement si autorisé et refus d'une
   nouvelle admission après archivage ; laisser finir les travaux déjà admis.

Les versions de dépendances, fichiers présents dans les images, signatures
physiques, modèle Ollama installé et qualité réelle du résultat restent à vérifier.

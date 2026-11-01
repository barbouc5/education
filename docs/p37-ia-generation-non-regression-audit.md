# P3.7 — Audit de non-régression du parcours IA

Audit du 30 octobre 2026, sur les sources présentes dans l'espace de travail.
Aucun code, test, configuration ou migration modifié. Aucun appel réel à Ollama,
aucune exécution Robot, aucun déploiement Docker et aucune connexion à la base P3.7.
Seul ce rapport a été ajouté au dépôt.

## Résultat et portée

Les **348 tests backend** sélectionnés réussissent. Les suites Angular exécutées
comptent **439 réussites, aucun échec et un test préexistant ignoré**. Le build
Angular réussit. Aucune régression n'est reproduite dans ce périmètre automatisé.

Ces résultats vérifient des traitements avec modèle simulé, des frontières de
services et des transactions PostgreSQL isolées. Ils ne démontrent ni la qualité
sémantique du modèle installé, ni sa disponibilité, ni la réussite d'un parcours
réel Angular → Spring → Ollama → PostgreSQL. Les limites et points de vigilance
sont détaillés ci-dessous.

Deux points de configuration doivent être résolus avant une validation IA réelle :

1. L'overlay `docker-compose.p37.e2e.yml` dirige explicitement Ollama vers une
   sentinelle qui répond **503**. Cette configuration est volontaire pour prouver
   l'absence d'appels externes pendant les essais déterministes.
2. Le `RestTemplate` injecté dans le client Ollama ne définit pas explicitement de
   timeout de connexion/lecture. Le proxy donne en outre des budgets différents
   aux routes historiques et aux routes actuelles sous `/api/test-projects`.

L'état des conteneurs et leurs paramètres effectifs n'ont pas été inspectés.
Il n'est donc pas établi que la P3.7 déployée utilise encore cette sentinelle.

## 1. Cartographie des parcours

### A. IA historique : génération directe d'un fichier Robot

```text
POST /api/robot-scenarios/generate
  RobotScenarioController
  → TestProjectService.resolveContext(projectId, environmentId, true)
  → contrôle local CREATE_DRAFT
  → RobotScenarioGenerationService.generate(description, projectId)
  → ProjectRobotCatalogService.loadRequiredForGeneration
  → RobotScenarioPromptBuilder.build / buildCorrection
  → OllamaClient.generateJson
  → RobotPlanParser + RobotPlanValidator
  → RobotFileGenerator
  → RobotSuiteStorage.publish
  → plan, source, référence de fichier, published=true, version de configuration
```

Ce parcours exige un contexte projet/environnement et un catalogue admissible à la
génération. Le modèle produit directement un plan JSON. Le prompt contient le
contrat et les capacités du catalogue du projet. Les étapes, mots-clés, arguments
et certaines routes métier explicites sont contrôlés côté Java. Une seule
correction est autorisée après un échec de parsing ou de validation : au maximum
deux appels au modèle. Une erreur de transport remonte directement.

La publication est ici une écriture de fichier dans le stockage existant. Ce
service ne crée **aucune ligne scénario/version DRAFT** et ne constitue pas une
publication métier V11. Son indicateur `published` ne doit pas être interprété
comme une preuve V11. Le service Angular `RobotScenarioService` conserve cet
endpoint ; le formulaire IA actuel de `/scenarios` utilise le parcours B.

### B. IA actuelle dans `/scenarios` : compréhension, preview, DRAFT

```text
ScenarioWorkflowCenterComponent, mode AI par défaut
  → ScenarioWorkbenchComponent / ScenarioWorkbenchSession
  → RobotPlanPreviewApiService.createCoherentPreview
POST /api/test-projects/{projectId}/test-specifications/previews
  RobotPlanPreviewController : autorisation avant appel modèle
  → TestSpecificationAnalysisService.analyzeWithEvidence
    → catalogue certifié du projet
    → références métier RAG si explicitement activées
    → BusinessUnderstandingPromptBuilder
    → OllamaClient.generateJson
    → compréhension métier JSON + validation
    → BusinessToRobotMappingService
    → DeterministicRobotPlanAssembler
  → RobotPlanPreviewService.store : nouvelle vérification catalogue/V4
  → preview persistée, plan/traces et analyse cohérents

Confirmation explicite de création dans le formulaire
POST /api/test-projects/{projectId}/scenarios/from-preview
  → DraftScenarioCreationService.create
  → vérification acteur, intégrité, expiration et catalogue
  → création du parent et de sa version V1 DRAFT, sans source Robot publiée
  → provenance et consommation de preview dans la même transaction
  → reçu serveur, actualisation de /scenarios et ouverture de la version
```

Une route indépendante `POST /api/test-projects/{projectId}/test-specifications/analyze`
(`TestSpecificationController`) retourne l'analyse sans persister une preview.
Le formulaire cohérent ne doit pas appeler `/analyze` en secours : analyse et plan
proviennent de la même réponse `/previews`.

Le modèle de compréhension reçoit des instructions métier strictes, sans être
chargé de choisir les keywords exécutables. Les éventuels candidats Robot hérités
de la réponse sont éliminés. Le serveur décide du mapping, de l'admissibilité et
du plan. Les chaînes singleton autorisées sont normalisées en tableaux sans
inventer de valeurs ; les objets, nombres et structures invalides sont refusés.
Les fences Markdown sont tolérées. Une compréhension incomplète ou un mapping
bloqué produit un refus explicite, sans création de brouillon.

Le service d'analyse effectue un seul appel Ollama. Le mécanisme de seconde
tentative du parcours A ne s'applique pas automatiquement à B.

### C. D6 structuré sans IA

```text
DeterministicScenarioFormComponent
  → découverte des capacités et étapes structurées
POST /api/test-projects/{projectId}/deterministic-previews
  DeterministicPreviewController → DeterministicPreviewService
  → PreviewValidationService.designCatalog / DesignCatalogService
  → DeterministicScenarioMappingService + DeterministicRobotPlanAssembler
  → snapshot logique schemaVersion=2, preuve HMAC, preview persistée
POST /api/test-projects/{projectId}/scenarios/from-deterministic-preview
  DeterministicDraftScenarioController → DeterministicDraftScenarioCreationService
  → vérification preuve, catalogue, expiration, idempotence
  → parent + V1 DRAFT + provenance + consommation
```

Une nouvelle version structurée passe par
`POST /api/test-projects/{projectId}/scenarios/{scenarioId}/versions/from-deterministic-preview`
(`DeterministicDraftVersionController` / `DeterministicDraftVersionCreationService`).
Elle respecte les compteurs V16 et la filiation immuable V15. Aucun de ces
traitements n'appelle Ollama.

Le D6 récent utilise un catalogue logique admissible à la conception. Les parcours
IA A/B conservent `loadRequiredForGeneration`, avec les exigences physiques V4.
Un projet qui permet une preview structurée peut donc encore refuser une preview
IA avec un diagnostic de catalogue/certification. Cette différence figure dans
les sources et tests ; elle ne démontre pas une régression à elle seule.

### Composants et persistance partagés

- Identité simulée, PROJECT_ACCESS, permissions explicites et jeton administratif.
- Catalogue par projet, ressources/keywords, registre de capacités, mapping et
  validation des signatures ; les snapshots logique/physique restent distincts.
- `PreviewValidationService` : verrou projet puis ressources et contrôles de contexte.
- `test_robot_plan_preview`, `test_robot_scenario_provenance`,
  `test_robot_scenario`, `test_robot_scenario_version`.
- `RobotScenarioPersistenceRepository` et compteur de versions V16.
- Validation métier, préparation, publication V11 et admission d'exécution.
- `DeletionService`, contrôles d'archivage et composants de suppression Angular.

La provenance IA schema 1 utilise `PreviewEvidence` et son hash historique. Les
preuves structurées utilisent `DeterministicPreviewEvidence`, schema 2 et HMAC.
`ScenarioProvenanceService` distingue ces formats. Le libellé technique
`Kind.DETERMINISTIC` couvre aussi une provenance IA vérifiée, qui porte
`generationMode="AI"` : ce libellé seul ne signifie pas « sans IA ».

Les endpoints historiques de gestion manuelle demeurent disponibles via
`RobotScenarioManagementController` : création parent/version depuis un plan,
lecture, publication et archivage. L'IA `/from-preview` crée V1 ; elle n'est pas
un endpoint de régénération IA dans une version existante.

## 2. Interactions avec suppression et archivage

La suppression recherche la validation métier dans tout l'historique persistant du
parent, indépendamment du format IA/structuré et du statut courant de la version.

| Situation | Comportement audité |
|---|---|
| DRAFT IA jamais validé, provenance/consommation exclusives | Suppression physique autorisée sous les contrôles existants |
| Simple référence à une configuration certifiée V4 | Configuration et certification conservées ; référence seule non bloquante |
| Suppression réussie | Provenance → preview consommée → version(s) → parent si ciblé, même transaction |
| Même commande pendant l'existence du DRAFT | Même reçu, pas de création supplémentaire |
| Ancien previewId après suppression | `404 PREVIEW_NOT_FOUND`, aucune recréation implicite |
| Nouvelle preview après suppression | Nouvelle création permise |
| Validation historique d'une version du parent | Toutes les versions protégées, archivage du parent possible |
| Filiation V15, publication durable, exécution/rapport ou autre preuve protégée | Refus et motif backend conservé |
| Parent ARCHIVED | Aucune nouvelle version, validation, préparation, publication, exécution ou rejeu |
| Travail déjà admis avant archivage | Exécution autorisée à continuer ; finalisation interne V11 conserve ses contrôles |

Les archives restent consultables. Le filtre Actifs / Archivés / Tous dépend du
statut du parent, sans exclusion des scénarios IA. La création démarre dans le mode
AI, et la liste est rechargée après un reçu DRAFT. Les icônes de suppression utilisent
l'admissibilité serveur, puis une confirmation et une revérification au DELETE.

## 3. Ollama : configuration et erreurs — contrôle statique

| Source | URL/modèle constatés dans les fichiers |
|---|---|
| `EduPilot-ai/src/main/resources/application.yml` | `ollama.api-url=${OLLAMA_API_URL:http://localhost:11434/api/generate}`, `ollama.model=${OLLAMA_MODEL:gemma2:2b}` |
| `application-local.yml` | URL locale littérale `http://localhost:11434/api/generate` ; priorité des variables d'environnement Spring à conserver |
| `docker-compose.integration.yml` et `integration/.env.integration` | URL `http://host.docker.internal:11434/api/generate`, modèle `gemma2:2b`, via `IT_OLLAMA_API_URL` / `IT_OLLAMA_MODEL` |
| `docker-compose.p37.e2e.yml` ajouté après integration | Remplace explicitement l'URL par `http://p37-egress-sentinel:11434/api/generate` ; modèle hérité, donc `gemma2:2b` avec les fichiers présents |
| `integration/p37-egress-sentinel.conf` | Port 11434, réponse 503 à toutes les requêtes |

L'URL et le modèle du client Java sont injectés depuis les propriétés Spring ; le
client ne contient pas d'URL de déploiement codée en dur. Les valeurs locales par
défaut et l'override de banc figurent dans la configuration. Une modification de
la seule variable `IT_OLLAMA_API_URL` ne remplace pas la valeur littérale imposée
par l'overlay P3.7 chargé ensuite. La documentation du banc décrit cette sentinelle
comme une protection volontaire du parcours déterministe.

`RestTemplateOllamaClient.generateJson` transmet `model`, `prompt`, `stream=false`,
`format="json"`, `options.temperature=0` à l'URL injectée. Il attend un champ
`response` textuel dans l'enveloppe. Le parsing et la validation du JSON contenu
restent à la charge des services appelants.

Les erreurs réseau/HTTP sont converties en `OllamaUnavailableException` avec des
catégories internes TIMEOUT / CONNECTION / HTTP / TRANSPORT. Une enveloppe sans
réponse textuelle est refusée. Les logs du client évitent prompt, réponse, URL et
secrets. La capture complète est optionnelle et désactivée par défaut ; son
activation réelle n'a pas été inspectée.

`AppConfig.restTemplate()` retourne `new RestTemplate()` sans réglage explicite
de connexion/lecture. Les tests injectent notamment `SocketTimeoutException` ;
ils vérifient sa conversion, pas le déclenchement réel d'un délai maximal.
Dans `EduPilot-test-web/nginx.conf`, les routes `/api/robot-scenarios` ont
`proxy_read_timeout 180s`. Le bloc `/api/test-projects`, employé par la preview IA
actuelle, ne fixe pas ce délai et dépend donc de l'héritage Nginx (normalement
60 s en configuration standard). Le budget effectif du proxy déployé reste à vérifier.
L'annulation HTTP côté Angular ne prouve pas l'annulation d'un calcul déjà lancé côté modèle.

Erreurs exposées :

- Transport Ollama indisponible : HTTP 502, `AI_SERVICE_UNAVAILABLE`.
- Réponse invalide : HTTP 502, `AI_RESPONSE_INVALID`.
- Plan historique refusé après correction : HTTP 422, `ROBOT_PLAN_REJECTED`.
- Catalogue indisponible : HTTP 409, `PROJECT_ROBOT_CATALOG_UNAVAILABLE`, statut
  d'admissibilité transmis lorsqu'il est disponible.
- Preview non assemblée : HTTP 409 avec diagnostics cohérents quand disponibles.
- Permissions : HTTP 401/403 conservés ; aucune autorisation simulée côté Angular.

Le handler `/previews` utilise souvent « Operation preview/DRAFT refusee », même
pour 502 IA. Le Workbench conserve le code HTTP/métier dans son état, mais le
message utilisateur peut manquer de précision. Le `catch (Exception)` de l'analyse
classe aussi une défaillance interne de mapping dans les réponses IA invalides :
c'est un risque de diagnostic à examiner, sans panne reproduite ici.

## 4. Tests backend exécutés

Exécution Java 21/Maven dans une copie de sources sous `/tmp/edupilot-v17/check`,
pour préserver l'arbre de travail. Commande depuis le module `EduPilot-ai` :

```bash
mvn -Dtest=RestTemplateOllamaClientTest,RobotScenarioGenerationServiceTest,RobotScenarioControllerTest,TestSpecificationAnalysisServiceTest,TestSpecificationExceptionHandlerTest,RobotPlanParserTest,RobotPlanValidatorTest,RobotFileGeneratorTest,ProjectRobotCatalogIsolationTest,RobotPlanPreviewServiceTest,RobotPlanPreviewControllerTest,RobotPlanPreviewAnalysisContractTest,DraftScenarioCreationServiceTest,DeletionPostgresIntegrationTest,ScenarioPreparationServiceTest,ScenarioPublicationServiceTest,RobotScenarioManagementServiceTest,DeterministicPreviewServiceTest,DeterministicPreviewProofVerifierTest,DeterministicPreviewSemanticValidatorTest,DeterministicDraftScenarioControllerTest,DeterministicDraftVersionCreationServiceTest,LogicalDesignWorkflowTest,CreatorPermissionsPostgresIntegrationTest,LocalDraftSecurityTest,ScenarioExecutionAdmissionServiceTest,VersionedRobotExecutionServiceTest -Dedupilot.deletion.scratch-port=55479 test
```

Le client HTTP ou l'interface Ollama sont doublés. Les fichiers de source générés
par les fixtures restent dans des répertoires de test. Les deux suites SQL
sélectionnées utilisent un PostgreSQL natif isolé, port 55479, bases neuves à noms
aléatoires. Aucune suite Testcontainers ni aucun conteneur Robot n'a été lancé.
Le serveur PostgreSQL temporaire est arrêté après vérification.

| Classe | Réussis | Échecs/erreurs/ignorés |
|---|---:|---:|
| `RestTemplateOllamaClientTest` | 7 | 0 |
| `RobotScenarioGenerationServiceTest` | 16 | 0 |
| `RobotScenarioControllerTest` | 13 | 0 |
| `TestSpecificationAnalysisServiceTest` | 30 | 0 |
| `TestSpecificationExceptionHandlerTest` | 2 | 0 |
| `RobotPlanParserTest` | 9 | 0 |
| `RobotPlanValidatorTest` | 12 | 0 |
| `RobotFileGeneratorTest` | 2 | 0 |
| `ProjectRobotCatalogIsolationTest` | 3 | 0 |
| `RobotPlanPreviewServiceTest` | 6 | 0 |
| `RobotPlanPreviewControllerTest` | 5 | 0 |
| `RobotPlanPreviewAnalysisContractTest` | 18 | 0 |
| `DraftScenarioCreationServiceTest` | 21 | 0 |
| `DeletionPostgresIntegrationTest` | 36 | 0 |
| `ScenarioPreparationServiceTest` | 32 | 0 |
| `ScenarioPublicationServiceTest` | 19 | 0 |
| `RobotScenarioManagementServiceTest` | 8 | 0 |
| `DeterministicPreviewServiceTest` | 8 | 0 |
| `DeterministicPreviewProofVerifierTest` | 5 | 0 |
| `DeterministicPreviewSemanticValidatorTest` | 5 | 0 |
| `DeterministicDraftScenarioControllerTest` | 2 | 0 |
| `DeterministicDraftVersionCreationServiceTest` | 3 | 0 |
| `LogicalDesignWorkflowTest` | 23 | 0 |
| `CreatorPermissionsPostgresIntegrationTest` | 14 | 0 |
| `LocalDraftSecurityTest` | 16 | 0 |
| `ScenarioExecutionAdmissionServiceTest` | 5 | 0 |
| `VersionedRobotExecutionServiceTest` | 28 | 0 |
| **Total** | **348** | **0** |

Les tests couvrent la description naturelle, le prompt et son transfert au client,
les réponses exploitables et invalides, la correction historique, les erreurs et
catégories de timeout simulées, les refus de catalogue avant appel au modèle,
la preview cohérente et les autorisations avant appel IA.

`realIaCreationIsIdempotentUntilDeletionAndOldPreviewCannotRecreate` emploie le vrai
service de création et les vraies tables PostgreSQL, avec validation de catalogue
doublée : création/retry, nettoyage, refus de l'ancien previewId, nouvelle preview
et recréation. Les tests voisins vérifient rollback FK, protection de certification,
validation historique d'une autre version, filiation V15 et concurrence. Le test
`archivedScenarioRejectsBusinessValidationAndSourcePreparation` utilise la preuve
IA historique du fixture ; les gardes de versions/publication/exécution sont
aussi couvertes. Il n'y a pas de test unique connectant un véritable HTTP Ollama
à cette persistance, ni de test réel d'expiration d'un appel réseau lent.

## 5. Tests Angular et compilation exécutés

Même copie de sources, avec dépendances Linux existantes. Aucun fichier de code
ni `node_modules` Windows du dépôt modifié.

| Commande depuis `EduPilot-test-web` | Résultat |
|---|---|
| `npm run test:contracts` | 132 réussis, 0 échec |
| `npm run test:workbench` | D2 : 71 réussis, 1 ignoré ; formulaire déterministe : 13 réussis ; catalogue : 24 réussis |
| `npm run test:drafts` | 53 réussis, 0 échec |
| `npm run test:ui` | 146 réussis, 0 échec |
| `npm run build` | Réussi, avertissements existants de fichiers TypeScript inutilisés |
| `git diff --check -- EduPilot-ai EduPilot-test-web` | Réussi |

Les suites utilisent des transports Angular simulés/JSDOM : formulaire IA,
chargement, champs et limites, endpoint `/previews`, affichage compréhension/plan/
traces, refus 409, erreurs réseau/HTTP, double clic, saisie modifiée, changement de
projet, réponses tardives, expiration, payload `/from-preview`, reçu serveur,
consultation froide et actualisation de la liste. Les contrats couvrent aussi
l'ancienne route `/api/robot-scenarios/generate`.

Les tests UI couvrent les corbeilles, la confirmation, les dépendances, les
conflits 409 et l'archivage. Le filtrage Actifs / Archivés / Tous est testé.
La suppression UI est testée avec une admissibilité simulée, et la suppression
IA réelle avec SQL dans la suite backend ; aucun test navigateur de bout en bout
ne relie ces deux frontières dans cette intervention.

Le test ignoré préexistant est nommé « Workflow Center garde l’IA par défaut et
permet le mode déterministe sans mutation automatique ». Son motif enregistré est
« sélecteur de projet vide : project-a attendu ». L'état initial AI est visible
dans le code et les formulaires IA sont testés ailleurs, mais cette composition
précise ne dispose pas d'un résultat automatisé passant. Cela reste une limite,
sans confirmation d'un défaut réel en navigateur.

## 6. Compatibilité Robot — sans exécution

Le contrôle statique et les tests du parser/validateur/générateur vérifient le
schéma du plan, les keywords autorisés du projet, les arguments, routes et
valeurs autorisées, l'isolation entre catalogues et la source générée. Le générateur
réutilise les imports Resource et les keywords de setup/teardown du profil, avec
le séparateur Robot prévu. Le modèle ne fournit pas de Python exécutable ni de
source Robot libre dans les parcours contrôlés.

Dans B, la création DRAFT conserve un plan et sa provenance ; la préparation
ultérieure doit encore satisfaire validation métier, intégrité et V4 avant
publication V11. Une preview structurée ou un plan assemblé ne garantit donc pas
une exécution admissible. La suppression d'un DRAFT conserve les ressources et
certifications indépendantes ; l'archivage ne réécrit pas les preuves.

Aucun `robot --dryrun`, Robot Framework, Runner ou import réel des ressources du
conteneur déployé n'a été exécuté. La disponibilité des fichiers et signatures
dans les images P3.7, ainsi que le comportement de l'application testée, restent
hors du périmètre démontré.

## 7. Constats, risques et propositions — sans implémentation

| Constat | Qualification / conséquence | Proposition soumise à validation |
|---|---|---|
| Tous les tests sélectionnés passent | Aucune régression reproduite dans les fixtures | Conserver les suites ; compléter par validation réelle isolée |
| Overlay P3.7 vers sentinelle 503 | Blocage IA certain si cet overlay reste effectif sans surcharge ultérieure ; intentionnel pour D6 | Prévoir un override local IA explicite, distinct du banc sans appels externes, chargé après l'overlay ; vérifier URL et modèle effectifs |
| Timeout Java non configuré | Appel potentiellement très long, backend continuant après abandon client | Propriétés de timeout Ollama dédiées, bornées, sans modifier celles du Runner |
| Budget proxy différent entre A et B | Cold start du modèle pouvant produire un 504 avant la réponse backend | Définir un budget cohérent proxy/client/backend et tester une réponse lente réelle simulée au niveau HTTP |
| IA exige V4, conception structurée schema 2 logique | Nouveau projet déterministe utilisable mais IA refusée avant modèle | Documenter cette différence et afficher l'admissibilité physique réelle ; ne pas assouplir V4 automatiquement |
| Handler preview générique et catch d'analyse large | Diagnostic utilisateur parfois peu précis, panne interne pouvant ressembler à une mauvaise réponse modèle | Messages distincts pour IA indisponible/invalide et erreurs internes de pipeline, avec codes conservés |
| Un test de composition Angular est ignoré | Couverture incomplète du sélecteur projet et du changement de mode | Diagnostiquer le fixture, puis réactiver le test après validation ; vérifier la composition au navigateur |
| Stockage/preuves communs IA et D6 | Une modification de cleanup/format peut affecter les deux | Ajouter ultérieurement un parcours intégré avec HTTP Ollama simulé, preview, DRAFT, validation/archivage ou suppression et recréation |
| Parcours direct publie un fichier sans parent/version | Son résultat ne prouve pas V11 ni la persistance d'un DRAFT | Préserver sa compatibilité et documenter sa portée ; toute convergence de cycle de vie nécessite une décision séparée |

Ces points sont des constats statiques, différences de contrats ou limites de
couverture. Ils ne permettent pas d'attribuer une nouvelle régression aux derniers
changements. Aucun correctif n'est appliqué dans cet audit.

## 8. Procédure de vérification manuelle Angular / Ollama

À exécuter ultérieurement sur un environnement isolé autorisé. Les étapes de
preview/DRAFT/validation/archive écrivent des données ; elles ne doivent pas être
lancées sur les scénarios réels P3.7 ou P38 pendant cette phase d'audit.

1. Faire confirmer les overlays effectivement déployés, l'URL Ollama finale et le
   modèle installé. Vérifier en lecture seule que l'URL vise le service attendu et
   que le modèle configuré est disponible, sans démarrer ni reconfigurer Ollama.
   Avec la sentinelle, attendre un refus IA explicite plutôt qu'une génération.
2. Ouvrir `/scenarios`, sélectionner un projet de validation dont le catalogue est
   physiquement admissible, fournir le jeton habituel, puis « Nouveau scénario ».
   Contrôler le mode « Génération avec IA », la sélection projet et les filtres.
3. Saisir une demande explicite correspondant aux capacités réelles du catalogue,
   par exemple une navigation et une vérification de titre avec valeurs exactes.
   Conserver des données de test non sensibles. Dans Réseau, vérifier un seul POST
   `/test-specifications/previews`, avec `businessRequest` et le bon UUID projet.
4. Observer chargement, compréhension, diagnostics, plan et traces. Une demande
   incomplète doit demander des précisions ; un mapping impossible doit rester
   bloqué. Ne pas remplacer ces refus par un succès supposé. Modifier la saisie et
   changer de projet pour vérifier l'invalidation du résultat antérieur.
5. Pour une preview admissible, créer explicitement le DRAFT avec nom et
   description. Vérifier `/scenarios/from-preview`, le previewId exact et le reçu
   projet/scénario/version. Contrôler la présence de V1 DRAFT dans `/scenarios`, sa
   consultation après rechargement et l'absence de publication/exécution implicite.
6. Sur un brouillon jetable autorisé, vérifier corbeille rouge, annulation sans
   DELETE, puis suppression confirmée. Vérifier liste/compteurs, conservation de
   la configuration V4 et possibilité de recommencer avec une nouvelle preview.
   Tester l'ancien previewId uniquement dans un outil de test isolé : 404 attendu.
7. Sur un autre scénario de validation autorisé, effectuer une validation métier
   explicite. Vérifier la protection de toutes les versions et l'archivage avec
   confirmation. Contrôler Actifs / Archivés / Tous, preuves consultables et refus
   de nouvelles admissions. Ne pas publier ni lancer Robot pour cet audit.
8. Tester les erreurs avec fixtures ou réseau contrôlé : 401/403, catalogue 409,
   IA 502, proxy 504, réponse mal formée et perte de connexion. Vérifier absence de
   retry/création/succès implicites et conservation des codes de diagnostic.
9. Relever temps à froid/à chaud, modèle effectif, statut HTTP et résultat métier.
   Une vraie réponse Ollama doit être évaluée sur son contenu, pas seulement son
   code HTTP. Tester mobile/clavier et le passage IA ↔ déterministe sans mutation
   automatique dans ce même environnement de validation.

## Vérifications réelles restant à effectuer

- Paramètres et disponibilité réels d'Ollama déployé, modèle réellement installé.
- Qualité métier, variabilité, latence à froid/à chaud et réponses du modèle réel.
- Budget effectif Nginx/Spring/modèle et comportement après timeout/annulation.
- Parcours complet au navigateur avec persistance, rendu et changements de mode.
- Ressources Robot de l'image déployée et exécution future, dans une phase autorisée.

Les sources et migrations ont été contrôlées par empreinte avant/après audit.
La réussite des tests avec Ollama simulé ne valide pas ces points réels.

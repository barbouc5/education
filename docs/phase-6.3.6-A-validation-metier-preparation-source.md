# EduPilot 6.3.6-A - Validation metier et preparation de source

Date : 22 octobre 2026. Branche : feature/ba-ia-robot-generation.

## Livraison et perimetre

Validation metier humaine explicite, verification de provenance persistante et preparation transactionnelle de source pour les DRAFT deterministes. Les nouvelles actions ne publient aucun fichier, ne lancent aucune execution et ne certifient aucun mot-cle. Aucun appel Ollama supplementaire n'est introduit. La source Robot existe en memoire puis en PostgreSQL uniquement.

Les DRAFT historiques avec source conservent leur flux existant. Une version preparee par cette sous-phase reste DRAFT sans reference de suite ni date de publication. Le flux historique refuse sa publication avec SCENARIO_DETERMINISTIC_PUBLICATION_NOT_AVAILABLE. Le refus SCENARIO_DRAFT_SOURCE_NOT_GENERATED reste conserve pour les versions encore sans source.

## Contrats Java

Dans robot/scenario/preparation :

- DeterministicScenarioVerifier : controle actif/DRAFT, appartenance, provenance, plan en base, contexte certifie et empreinte du contenu.
- ScenarioBusinessValidationService : lecture du contenu a examiner et validation humaine explicite.
- ScenarioSourcePreparationService : generation par RobotFileGenerator, hash UTF-8, enregistrement transactionnel et verification des repetitions.
- ScenarioPreparationRepository : verrous, lecture de provenance et ecritures des preuves.
- PreparationContracts : Review, VerifiedDraft, Provenance, BusinessValidation/ValidationRow et SourcePreparation/PreparationRow.
- ScenarioPreparationController et ScenarioPreparationExceptionHandler : API strictes et erreurs metier.

La verification reconstruit le mapping et l'assemblage par les composants de 6.3.2 a 6.3.4, via PreviewValidationService. Elle ne prend jamais une identite d'objet Java comme preuve entre operations.

## API

Prefixe : /api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}.

| Methode et suffixe | Entree | Resultat |
|---|---|---|
| GET /business-validation/content | Identifiants de route | Contenu metier, plan serveur, provenance et contentHash |
| POST /business-validation | expectedContentHash, idempotencyKey | Validation persistante, auteur/origine et date |
| POST /robot-source | validationId, expectedContentHash | Metadonnees persistantes de preparation |

Les POST retournent HTTP 200 pour creation et repetition identique. La source est consultable par le GET historique de version ; aucun plan ni source n'est accepte en entree des nouveaux POST.

Exemple de validation apres lecture du contenu :

```json
{ "expectedContentHash": "<empreinte retournee par le serveur>", "idempotencyKey": "<cle explicite du client>" }
```

Exemple de preparation apres validation :

```json
{ "validationId": "<id retourne par la validation>", "expectedContentHash": "<meme empreinte courante>" }
```

Les champs inconnus sont refuses, notamment auteur, permissions, robotPlan, source, mots-cles et certificats. Les headers X-* proposant une identite, un auteur, un role ou des permissions sont refuses. Ils ne fournissent jamais une identite.

## Securite locale

ProjectAuthorizationService conserve ses contrats et ajoute VALIDATE_SCENARIO et PREPARE_ROBOT_SOURCE. PROJECT_ACCESS est requis pour toutes les nouvelles operations. CREATE_DRAFT ne donne aucun de ces deux droits.

Le mock existant reste desactive par defaut, exige local et une activation explicite, une ecoute loopback, une identite serveur et une liste explicite de projets et permissions. Aucune authentification reelle ni RBAC complet n'est ajoute. Les mutations gardent AdminMutationFilter.

Pour autoriser ces actions dans une configuration locale deja correctement activee, ajouter explicitement les droits voulus, par exemple :

```properties
edupilot.security.local-mock.permissions=PROJECT_ACCESS,CREATE_DRAFT,VALIDATE_SCENARIO,PREPARE_ROBOT_SOURCE
```

Cette ligne n'active pas le mock a elle seule. Le token administratif reste une protection independante et ne devient pas une identite. Les auteurs SIMULATED restent identifiables dans les deux audits. Un acteur autorise a preparer peut utiliser une validation faite par un autre acteur autorise ; aucune separation obligatoire de personnes n'est inventee dans cette sous-phase.

## Provenance, validation et empreintes

La verification exige un scenario actif et une version DRAFT du bon projet/scenario, avec une provenance deterministe persistante. Elle compare :

- version, projet, preview et auteur de la provenance avec son contenu canonique ;
- SHA-256 du contenu conserve et empreinte du preview d'origine ;
- consommation effective du preview pour le meme scenario et la meme version ;
- egalite du plan de la version PostgreSQL avec celui de la provenance ;
- version catalogue de la version et de l'assemblage ;
- catalogue V4 actuellement eligible, empreinte du snapshot, registre et ruleset ;
- comprehension, capacites, bindings, signatures, arguments, assertions et traces reconstruits.

La provenance d'un preview deja consomme reste une preuve historique : son expiration initiale n'est pas reappliquee au DRAFT. Une certification courante est en revanche requise, y compris pour la lecture du contenu et la validation.

L'empreinte metier couvre une enveloppe versionnee avec projet, scenario, version, nom metier, description, RobotPlan canonique, version catalogue et hash de provenance. Le hash de provenance couvre lui-meme comprehension, traces, versions et contexte d'origine. Source et metadonnees de preparation sont exclues de l'empreinte metier pour que la preparation n'invalide pas sa propre approbation.

Le client doit retourner l'empreinte du contenu examine. Une empreinte obsolete produit SCENARIO_REVIEW_STALE. Une ancienne validation ne peut pas preparer un contenu different : BUSINESS_VALIDATION_STALE. L'ancien audit est conserve, mais ne constitue plus une validation actuelle. Aucun endpoint de modification du plan ou de ses arguments n'est ajoute.

Les audits portent leur propre empreinte d'integrite. Comme en 6.3.5, SHA-256 n'est pas une signature contre un administrateur pouvant reecrire les donnees et leurs empreintes.

## Preparation et idempotence

RobotFileGenerator est reutilise uniquement avec le plan canonique serveur et le snapshot courant verifie. La version de generation enregistree est 6.3.6-A/1. Une evolution des regles de generation devra traiter explicitement cette version.

Le hash source est SHA-256(source.getBytes(UTF_8)), sans serialisation JSON, ajout de guillemets ni normalisation de fin de ligne. Le nombre d'octets est conserve et teste avec des caracteres accentues.

Validation : la cle est unique par projet, auteur et origine. Une repetition du meme contenu retourne la meme validation/date. La meme cle pour d'autres parametres retourne BUSINESS_VALIDATION_IDEMPOTENCY_CONFLICT. Une nouvelle cle peut produire un nouvel evenement explicite de validation.

Preparation : une seule preparation par version. Le hash de requete inclut projet, scenario, version, validationId, acteur/origine et contentHash. Une repetition identique retourne le meme audit apres revalidation et verification de la source. Un autre auteur ou une autre validation produit SOURCE_PREPARATION_IDEMPOTENCY_CONFLICT. La source deja preparee n'est jamais remplacee silencieusement.

Une repetition exige toujours les preconditions actuelles, notamment DRAFT, permissions, integrite et V4 courante. Une certification expiree n'est jamais renouvelee automatiquement.

## Transactions et schema

Ordre de verrouillage : projet -> ressources actives triees -> scenario -> version -> provenance/preview -> audits. Le verrou projet rejoint le protocole de 6.3.5 et des mutations du catalogue. Les transactions Spring entourent les operations completes ; aucun appel externe ou I/O de fichier ne se produit a l'interieur.

La preparation recontrole V4 immediatement avant les ecritures. Un UPDATE conditionnel rattache source/hash uniquement si la version reste DRAFT sans source. L'audit est insere dans la meme transaction. Une erreur SQL annule ensemble les deux ecritures. La validation et son audit sont egalement transactionnels.

V10__add_business_validation_and_source_preparation.sql ajoute :

- une cle composite pour referencer la provenance existante ;
- test_robot_business_validation, liee a une version deterministe et a son projet ;
- test_robot_source_preparation, liee a la validation de la meme version et du meme projet ;
- contraintes d'unicite, formats SHA-256, origines et tailles ;
- triggers interdisant UPDATE et DELETE des nouveaux audits.

Les migrations V1 a V9 restent intactes. La source utilise les colonnes nullable introduites en V9. Les versions publiees conservent leur immuabilite existante.

## Tests executes

- Compilation Java 21 : mvn -o -q -DskipTests compile, reussie.
- Premiere batterie ciblee : services, mock et PostgreSQL, reussie.
- Batterie finale : 286 tests, 0 echec, 0 erreur, 0 ignore, dans 23 classes.
- Parmi ceux-ci : 57 tests PostgreSQL et 229 tests unitaires/HTTP/contexte Spring.
- 40 nouveaux cas par rapport aux 246 de 6.3.5 : 23 tests de services, 15 tests PostgreSQL et 2 tests de permissions locales.
- git diff --check : reussi.

Commande finale depuis EduPilot-ai :

```powershell
mvn -o -q "-Dedupilot.phase636a=true" "-Dedupilot.phase635b=true" "-Dtest=ScenarioPreparationServiceTest,ScenarioPreparationPostgresIntegrationTest,CertifiedPreviewPostgresIntegrationTest,PreviewPostgresIntegrationTest,CertificationRepositoryPostgresIntegrationTest,RobotScenarioPersistenceRepositoryPostgresIntegrationTest,DraftScenarioCreationServiceTest,LocalDraftSecurityTest,RobotPlanPreviewServiceTest,RobotPlanPreviewControllerTest,RobotScenarioManagementServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,DeterministicRobotPlanAssemblerTest,CertifiedCatalogEligibilityServiceTest,RobotScenarioControllerTest,RobotScenarioGenerationServiceTest,BusinessToRobotMappingServiceTest,BusinessUnderstandingValidatorTest,RobotCapabilityRegistryTest,ProjectRobotCatalogServiceTest,RobotPlanValidatorTest,RobotRunnerContextTest" test
```

| Classe | Tests | Echecs | Erreurs | Ignores |
|---|---:|---:|---:|---:|
| ScenarioPreparationServiceTest | 23 | 0 | 0 | 0 |
| ScenarioPreparationPostgresIntegrationTest | 15 | 0 | 0 | 0 |
| CertifiedPreviewPostgresIntegrationTest | 21 | 0 | 0 | 0 |
| PreviewPostgresIntegrationTest | 5 | 0 | 0 | 0 |
| CertificationRepositoryPostgresIntegrationTest | 5 | 0 | 0 | 0 |
| RobotScenarioPersistenceRepositoryPostgresIntegrationTest | 11 | 0 | 0 | 0 |
| DraftScenarioCreationServiceTest | 21 | 0 | 0 | 0 |
| LocalDraftSecurityTest | 16 | 0 | 0 | 0 |
| RobotPlanPreviewServiceTest | 6 | 0 | 0 | 0 |
| RobotPlanPreviewControllerTest | 5 | 0 | 0 | 0 |
| RobotScenarioManagementServiceTest | 6 | 0 | 0 | 0 |
| TestSpecificationAnalysisServiceTest | 30 | 0 | 0 | 0 |
| TestSpecificationResponseSerializationTest | 4 | 0 | 0 | 0 |
| DeterministicRobotPlanAssemblerTest | 11 | 0 | 0 | 0 |
| CertifiedCatalogEligibilityServiceTest | 13 | 0 | 0 | 0 |
| RobotScenarioControllerTest | 13 | 0 | 0 | 0 |
| RobotScenarioGenerationServiceTest | 16 | 0 | 0 | 0 |
| BusinessToRobotMappingServiceTest | 13 | 0 | 0 | 0 |
| BusinessUnderstandingValidatorTest | 25 | 0 | 0 | 0 |
| RobotCapabilityRegistryTest | 4 | 0 | 0 | 0 |
| ProjectRobotCatalogServiceTest | 10 | 0 | 0 | 0 |
| RobotPlanValidatorTest | 12 | 0 | 0 | 0 |
| RobotRunnerContextTest | 1 | 0 | 0 | 0 |
| TOTAL | 286 | 0 | 0 | 0 |

Les cinq classes PostgreSQL utilisent uniquement leurs propres PostgreSQLContainer neufs, sans reutilisation ni URL applicative. Image postgres:16-alpine, PostgreSQL 16.15, Testcontainers 1.21.4. Les variables de connexion ont ete controlees ; aucune connexion applicative heritee n'est utilisee. Le contexte Spring de regression desactive Flyway et configure le port local 1 pour sa datasource non sollicitee.

V1 a V10 ont ete appliquees exclusivement sur ces bases ephemeres. Le nouveau test construit V9, insere un DRAFT historique avec source et un DRAFT sans source, puis applique V10 et verifie leur conservation. La regression exerce aussi V8 -> V10. Aucune migration n'a ete appliquee a une base de travail.

Les tests 6.3.6-A utilisent les vrais repositories JDBC, le verificateur Ed25519 et les transactions Spring avec des attestations synthetiques et une cle ephemere. Aucun Runner ni fichier certifie n'est sollicite.

Les preuves PostgreSQL couvrent notamment : idempotence et concurrence de validation/preparation, unicite des audits, invalidation par metadonnees, plan/provenance alteres, V4 expiree, hash UTF-8, rollback apres erreur SQL, audits immuables et refus de publication physique d'une source preparee. Le test REST utilise les services reels et le PostgreSQL ephemere.

Les conteneurs sont supprimes par Testcontainers ; le controle final docker ps sur le label Testcontainers est vide. Aucun nettoyage Docker global n'est effectue.

## Inventaire

Nouveaux fichiers :

- robot/scenario/preparation/PreparationContracts.java
- robot/scenario/preparation/ScenarioPreparationRepository.java
- robot/scenario/preparation/DeterministicScenarioVerifier.java
- robot/scenario/preparation/ScenarioBusinessValidationService.java
- robot/scenario/preparation/ScenarioSourcePreparationService.java
- robot/scenario/preparation/ScenarioPreparationController.java
- robot/scenario/preparation/ScenarioPreparationExceptionHandler.java
- db/test-platform/V10__add_business_validation_and_source_preparation.sql
- tests robot/preview/ScenarioPreparationServiceTest.java
- tests robot/preview/ScenarioPreparationPostgresIntegrationTest.java
- ce document.

Fichiers existants modifies de facon ciblee :

- ProjectAuthorizationService.java : deux permissions.
- RobotScenarioPersistenceRepository.java : detection de provenance.
- RobotScenarioManagementService.java : maintien du refus de publication pour les DRAFT deterministes prepares.
- CertifiedPreviewPostgresIntegrationTest.java : compteur de migrations adapte de 9 a 10.
- LocalDraftSecurityTest.java : deux tests de permissions explicites.

Les 73 entrees initiales sont conservees. Les empreintes initiales des fichiers sont comparees ; seuls les quatre fichiers ci-dessus deja presents dans l'etat Git initial sont adaptes, en conservant leurs changements precedents. RobotScenarioPersistenceRepository etait initialement propre. Les quatre images et les documents precedents restent inchanges.

Etat Git final : 85 entrees (23 M, 1 AM et 61 non suivies), sans commit ni modification de l'index.

## Limites

Aucune interface Angular n'est ajoutee ou modifiee. Les reserves de build Angular complet, parcours navigateur et charge restent ouvertes. La duree V4 actuelle et le report de l'authentification reelle/RBAC sont conserves. Les auteurs du mock sont des auteurs simules, pas des utilisateurs authentifies.

Aucune publication physique, execution, certification automatique, connexion a une base de travail, modification de ressource certifiee, deploiement, commit ou push. La sous-phase 6.3.6-B attend une autorisation explicite.

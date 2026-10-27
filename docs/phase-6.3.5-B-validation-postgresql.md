# EduPilot 6.3.5-B - Validation PostgreSQL

Date : 21 octobre 2026. Branche : feature/ba-ia-robot-generation.

## Bilan

GO recommande pour cloturer 6.3.5, avec la reserve Angular complete ci-dessous. La batterie finale execute 246 tests dans 21 classes : 0 echec, 0 erreur, 0 ignore. Elle comprend 42 tests PostgreSQL dans quatre classes et les 204 tests de regression de 6.3.5-A. Aucun correctif applicatif, changement de schema ou changement architectural n'a ete necessaire.

## Verification prealable et isolation

Les 71 entrees Git ont ete inventoriees avant execution. Une empreinte SHA-256 de leur contenu a ete enregistree dans target/phase635b-baseline.json, ignore par Git. Le document 6.3.5-A, V9 et les trois classes PostgreSQL preparees ont ete lus.

Les trois classes preparees et la classe ajoutee construisent leur datasource exclusivement depuis getJdbcUrl/getUsername/getPassword de leur propre PostgreSQLContainer. Elles n'utilisent ni le contexte applicatif ni les fichiers application-local.yml, ni les connexions Docker Compose. Les noms de base et utilisateurs sont des constantes de test. Aucun montage de volume de travail ni reutilisation de conteneur n'est configure. La nouvelle classe verifie explicitement reuse=false et current_database().

L'inspection des noms de variables d'environnement Docker, Testcontainers, JDBC, datasource, PostgreSQL, Spring, Flyway et options JVM n'a trouve aucune variable de connexion ; seul MAVEN_HOME etait present dans ce filtre. Aucun fichier de configuration Testcontainers utilisateur n'etait present avant la premiere execution. Testcontainers a ensuite memorise sa strategie Npipe locale, sans connexion de base applicative.

Docker etait inaccessible dans le bac a sable (permission denied sur le pipe). La verification puis les tests ont ete executes hors du bac a sable apres autorisation. Docker etait disponible ; aucun remplacement par une base persistante n'a ete effectue.

Configuration effectivement observee :

- Java 21.0.11 ; Maven en mode hors ligne (-o).
- Testcontainers 1.21.4 ; strategie Npipe, docker_engine, hote localhost.
- Docker Desktop 4.93.0, moteur 29.8.1, API 1.56.
- Image postgres:16-alpine ; serveur PostgreSQL 16.15.
- Ports attribues dynamiquement ; aucune connexion au PostgreSQL existant d'EduPilot.
- Ryuk testcontainers/ryuk:0.12.0, nettoyage limite aux ressources Testcontainers de la session.

Bases de la batterie finale :

| Base ephemere | Port local | Utilisateur de test | Parcours migrations |
|---|---|---|---|
| edupilot_certification_test | 50692 | certification_test | base vierge -> V1 a V9 |
| certified_preview_isolated | 50717 | preview_test | base vierge -> V1 a V9 |
| preview_isolated_test | 51454 | preview_test | V1 a V8, insertion DRAFT historique, puis V9 |
| edupilot_scenario_test | 51499 | scenario_test | base vierge -> V1 a V9 |

Ces ports ont ete temporaires et ne doivent pas etre reutilises. Le controle final docker ps -a filtre sur label org.testcontainers=true ne retourne aucun conteneur. Aucun nettoyage Docker global, suppression de volume existant ou commande Compose n'a ete effectue.

Le test de contexte Spring de regression conserve son URL explicite sur 127.0.0.1:1/context-test et Flyway desactive ; il ne sollicite aucune connexion et ne migre aucune base.

## Executions

1. Les trois classes PostgreSQL preparees : 21 tests reussis (5 previews, 5 certification, 11 scenarios historiques).
2. Compilation de l'ensemble des sources de test : mvn -o -q -DskipTests test-compile, code retour 0.
3. Premiere validation complementaire sans Mockito : 18 tests reussis. Ajout ensuite de trois cas directement lies au perimetre : plan interdit apres JSONB, preview absent et endpoint REST de consommation, avec observation des verrous PostgreSQL.
4. Batterie finale ci-dessous : 246 tests reussis, code retour 0. Les executions preliminaires ne sont pas additionnees au total final.

```powershell
mvn -o -q "-Dedupilot.phase635b=true" "-Dtest=CertifiedPreviewPostgresIntegrationTest,PreviewPostgresIntegrationTest,CertificationRepositoryPostgresIntegrationTest,RobotScenarioPersistenceRepositoryPostgresIntegrationTest,DraftScenarioCreationServiceTest,LocalDraftSecurityTest,RobotPlanPreviewServiceTest,RobotPlanPreviewControllerTest,RobotScenarioManagementServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,DeterministicRobotPlanAssemblerTest,CertifiedCatalogEligibilityServiceTest,RobotScenarioControllerTest,RobotScenarioGenerationServiceTest,BusinessToRobotMappingServiceTest,BusinessUnderstandingValidatorTest,RobotCapabilityRegistryTest,ProjectRobotCatalogServiceTest,RobotPlanValidatorTest,RobotRunnerContextTest" test
```

Resultats releves dans les fichiers XML Surefire de la batterie finale :

| Classe | Tests | Echecs | Erreurs | Ignores |
|---|---:|---:|---:|---:|
| CertifiedPreviewPostgresIntegrationTest | 21 | 0 | 0 | 0 |
| PreviewPostgresIntegrationTest | 5 | 0 | 0 | 0 |
| CertificationRepositoryPostgresIntegrationTest | 5 | 0 | 0 | 0 |
| RobotScenarioPersistenceRepositoryPostgresIntegrationTest | 11 | 0 | 0 | 0 |
| DraftScenarioCreationServiceTest | 21 | 0 | 0 | 0 |
| LocalDraftSecurityTest | 14 | 0 | 0 | 0 |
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
| TOTAL | 246 | 0 | 0 | 0 |

## Migration et contraintes

V1 a V9 ont effectivement ete appliquees dans les bases temporaires. La nouvelle classe verifie neuf lignes de versions reussies dans flyway_schema_history. La migration V8 -> V9 preserve le DRAFT historique avec source et son SHA-256. Aucune migration historique ni V9 n'a ete modifiee.

Verifications effectives :

- insertion et relecture JSONB du preview, des dates et de son empreinte canonique ;
- stockage durable de la provenance et de l'origine SIMULATED ;
- scenario ACTIVE et version initiale DRAFT avec source et SHA-256 tous deux nuls ;
- refus SQL de publication de cette version, meme avec metadonnees de publication ;
- refus SQL d'un couple source/hash partiellement renseigne ;
- compatibilite des DRAFT historiques avec source ;
- contraintes historiques, unicite de version, references interprojets et immuabilite apres publication.

## Transactions, concurrence et verrous

CertifiedPreviewPostgresIntegrationTest utilise les repositories JDBC reels, le catalogue reel, le verificateur V4 reel, et un proxy Spring avec AnnotationTransactionAttributeSource et TransactionInterceptor. Il n'utilise pas Mockito. Les garanties ne reposent donc pas uniquement sur les cinq tests prepares, dont certains simulent le catalogue.

- Deux consommations identiques simultanees : meme resultat, un seul scenario et une seule provenance issue du preview.
- Deux consommations simultanees avec noms differents : un succes, un conflit PREVIEW_ALREADY_CONSUMED, un seul scenario cree.
- Repetition identique : identifiants de version et scenario conserves ; repetition differente : HTTP 409 verifie aussi par REST.
- Erreur SQL apres insertion de la provenance et mise a jour de consommation : rollback du scenario, de la version, de la provenance et de la consommation, par le proxy Spring, sans transaction ouverte par l'appelant. Le preview peut ensuite etre consomme normalement.
- Rollback explicite apres consommation, et panne injectee entre insertions et consommation : verifies sur PostgreSQL par les tests prepares.
- Projet different : preview introuvable ; auteur different mais autorise sur le projet : PREVIEW_ACTOR_MISMATCH ; aucune creation effective dans les deux cas.
- Ressource verrouillee en partage : une mise a jour SQL concurrente attend puis aboutit apres liberation, dans le test prepare.
- Desactivation administrative reelle commise avant le consommateur : celui-ci attend le verrou projet puis refuse le catalogue devenu indisponible.
- Consommateur avant desactivation administrative : la desactivation attend le commit du DRAFT puis aboutit.
- Les attentes des deux derniers cas sont observees dans PostgreSQL avec pg_blocking_pids, et pas uniquement deduites d'un delai Java.

Les chemins projet -> ressources triees -> preview sont executes par le code reel. Aucun interblocage n'est observe dans ces cas, avec des delais bornes. Cela ne constitue pas une preuve exhaustive pour toutes les mutations possibles ou pour une charge arbitraire.

## V4 et provenance

Les attestations de la nouvelle classe sont des fixtures synthetiques signees Ed25519 avec une cle ephemere generee par le JDK. La verification de signature, les repositories de certification, les manifests, le catalogue et les preuves en base utilisent le code reel. Aucun Runner n'est appele et aucun fichier Robot certifie n'est lu ou modifie par cette fixture.

Les refus sont verifies avant toute insertion DRAFT : signature V4 invalide, attestation expiree, preview expire, contenu altere, versions catalogue/registre/ruleset obsoletes, plan interdit ou trace incoherente. Pour le plan et les traces, le test recalcule volontairement le hash de contenu pour demontrer que la reconstruction deterministe refuse aussi une incoherence semantique.

La disparition de V4 entre l'analyse et le stockage empeche l'insertion du preview. Une attestation expiree n'est pas renouvelee par la consommation : le nombre d'attestations reste identique. Les signatures et preuves ajoutees par les fixtures sont exclusivement des donnees de test du conteneur.

Apres JSONB, le plan est egal en valeur mais constitue une autre instance Java. Le catalogue recharge est lui aussi une nouvelle instance : la creation reussit, ce qui confirme l'utilisation des valeurs/empreintes entre operations.

## Compatibilite et absence d'effets externes

Les endpoints historiques de liste et lecture de version sont verifies avec MockMvc et un service branche sur le PostgreSQL ephemere. Un DRAFT historique conserve sa source. L'endpoint historique de publication d'un nouveau DRAFT sans source retourne HTTP 422 et SCENARIO_DRAFT_SOURCE_NOT_GENERATED avant toute generation ou publication ; les dependances de generation/publication de ce test echoueraient explicitement si elles etaient appelees.

Le nouvel endpoint de consommation utilise le service transactionnel et la base reelle : creation, repetition, conflit, refus d'un header d'auteur et refus d'un plan fourni dans le corps sont verifies. Le controleur est construit sans dependance d'analyse pour cette consommation : toute utilisation de l'analyse ferait echouer ce test.

Le flux preview/DRAFT est construit sans client Ollama, publisher, generateur Robot ni service d'execution. La revalidation V4 ne depend d'aucun client reseau. Les tests de regression historiques utilisent leurs mocks existants ; aucun appel Ollama reel n'a eu lieu.

## TypeScript / Angular

La modification 6.3.5-A porte uniquement sur robotSource et robotSourceSha256, elargis a string|null. Le compilateur local d'EduPilot-test-web est absent. Un compilateur deja disponible dans EduPilot-web a permis cette verification ciblee sans installation :

```powershell
node EduPilot-web/node_modules/typescript/bin/tsc --noEmit --strictNullChecks --target ES2022 --module ES2022 --moduleResolution node --skipLibCheck EduPilot-test-web/src/app/core/models/persisted-robot-scenario.models.ts
```

Resultat : code retour 0.

La verification de toute l'application a aussi ete tentee depuis EduPilot-test-web :

```powershell
node ../EduPilot-web/node_modules/typescript/bin/tsc --noEmit -p tsconfig.app.json
```

Resultat : code retour 1. Les dependances locales @angular/core, @angular/common, @angular/forms, @angular/router, @angular/platform-browser, rxjs et tslib ne sont pas resolues ; d'autres erreurs de types decoulent egalement de ces imports manquants. Aucune installation ou modification globale d'outil n'a ete faite. La compilation complete Angular, ses templates et son build restent non verifies.

## Fichiers et preservation

Deux fichiers ajoutes pour cette sous-phase :

- EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/CertifiedPreviewPostgresIntegrationTest.java
- docs/phase-6.3.5-B-validation-postgresql.md

Aucun fichier existant corrige. Les 71 empreintes du debut de session sont identiques a la fin, y compris les images et le document de passation avec son etat AM. Les fichiers generes sous target sont ignores par Git. Etat Git final attendu et controle : 73 entrees, soit 22 M, 1 AM et 50 non suivies.

## Reserves et decision

GO recommande pour cloturer 6.3.5 sur le perimetre backend valide. Reserve : build complet Angular indisponible faute de dependances locales. Le modele modifie est verifie separement.

Ne sont pas couverts : tests de charge prolonges, toutes les combinaisons de mutations administratives, parcours navigateur complet, certification par un Runner reel ou preuve physique des fichiers. Ces executions ne sont pas necessaires pour revendiquer la validation PostgreSQL realisee et n'ont pas ete presentees comme reussies.

L'authentification reelle/RBAC et la publication des DRAFT sans source restent hors perimetre. Aucun deploiement, acces a une base de travail, nettoyage Docker global, commit ou push n'a ete effectue. La phase 6.3.6 n'est pas commencee ; toute nouvelle phase attend une validation explicite.

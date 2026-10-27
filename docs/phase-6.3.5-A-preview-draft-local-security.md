# EduPilot 6.3.5-A ? Preview persistant et DRAFT transactionnel

## Perimetre

Cette sous-phase ajoute un flux serveur distinct des creations historiques. Le preview est conserve dans PostgreSQL et identifie par un UUID aleatoire. La consommation cree un scenario ACTIVE, sa version initiale DRAFT sans source Robot, sa provenance et la consommation dans une transaction Spring unique. Aucune publication, execution, certification ou generation de source Robot n'est declenchee. Aucun nouvel appel Ollama n'est effectue lors de la consommation.

## API

- `POST /api/test-projects/{projectId}/test-specifications/previews` : corps strict `{ "businessRequest": "..." }`, reponse 201 avec `previewId`, `expiresAt`, `robotPlanAssembly` informatif. Authentification simulee et permissions verifiees avant l'analyse. Un assemblage refuse ne produit aucun preview.
- `POST /api/test-projects/{projectId}/scenarios/from-preview` : corps strict `{ "previewId": "...", "businessName": "...", "businessDescription": "..." }`, reponse 200 avec `scenarioId`, `versionId`, `versionNumber`, `publicationStatus`. Le statut 200 est commun a la creation et a sa repetition autorisee.

Aucun plan, auteur, permission, mot-cle, argument ou contexte de certification n'est accepte dans ces corps. Les proprietes inconnues sont refusees. Les headers X-* identifiant un auteur, utilisateur, role ou permission sont refuses. Aucun autre header ne fournit d'identite. Le filtre administratif existant reste obligatoire pour les deux POST.

Le nom et la description sont limites a 160 et 4000 caracteres, puis espaces de debut/fin retires. Le nom du scenario est une metadonnee distincte du nom immuable du RobotPlan canonique.

## Securite locale

Contrats : `CurrentActorProvider`, `ActorIdentity` (UUID et origine SIMULATED/AUTHENTICATED), `ProjectAuthorizationService` (PROJECT_ACCESS, CREATE_DRAFT). `LocalDraftSecurity` fournit une implementation fermee par defaut. Le token administrateur ne fournit jamais l'identite de l'auteur.

Configuration a fournir explicitement dans un environnement local, sans modifier les configurations de production :

```yaml
spring:
  profiles:
    active: local
server:
  address: 127.0.0.1
edupilot:
  security:
    local-mock:
      enabled: true
      actor-id: 00000000-0000-0000-0000-000000009001
      projects: 00000000-0000-0000-0000-000000000001
      permissions: PROJECT_ACCESS,CREATE_DRAFT
  robot:
    preview:
      ttl: PT10M
```

Le token administratif reste configure separement suivant le mecanisme existant. Sans `enabled=true`, les nouvelles operations refusent avec 503 DRAFT_SECURITY_UNAVAILABLE. Avec activation, seul le profil actif local (eventuellement accompagne de test) et une adresse 127.0.0.1 ou ::1 sont acceptes. Toute autre combinaison, notamment local+prod, provoque un refus au demarrage. L'identite et les listes de projets/permissions sont exclusivement cote serveur. Les listes vides sont refusees. L'origine SIMULATED est enregistree dans le preview, la provenance et le hash d'idempotence.

La duree par defaut est PT10M ; une duree positive jusqu'a un jour est acceptee. Le preview ne prolonge jamais la validite V4. L'authentification reelle, les roles, les droits projet persistants et le remplacement de cet adaptateur restent reserves a la phase securite.

## Preuves et revalidation

`TestSpecificationAnalysisService.analyzeWithEvidence` conserve la comprehension originale validee, la demande et le snapshot utilises ; `analyze` preserve sa reponse historique. La nouvelle API ne deserialise jamais AnalysisEvidence ou PreviewEvidence depuis un client.

Avant stockage puis avant creation, le serveur :

1. verrouille le projet et verifie son etat actif ;
2. verrouille en partage les ressources actives dans l'ordre des UUID ;
3. recharge le catalogue par loadRequiredForGeneration et revalide les garanties V4 existantes ;
4. compare projet, configuration, registre, ruleset et empreinte complete du snapshot ;
5. revalide la comprehension avec la demande originale ;
6. reconstruit le mapping et l'assemblage avec un snapshot courant coherent ;
7. compare integralement le plan et les traces a l'assemblage conserve ;
8. recontrole l'eligibilite V4 et l'expiration immediatement avant l'insertion.

La comparaison entre operations repose sur les valeurs et les empreintes, jamais sur l'identite d'objet Java. L'assembleur pur conserve son controle interne d'utilisation du meme snapshot pendant une reconstruction unique.

`PreviewCodec` applique une serialisation JSON canonique (proprietes et maps triees, dates ISO) et SHA-256. Le JSON relu est deserialise strictement puis recanonicalise : l'ordre ou les espaces de JSONB ne changent pas le hash. Le contenu comprend schema, identifiants, auteur, dates, comprehension, validation, plan, traces, versions et empreintes de catalogue/attestation. Les champs redondants de la ligne sont compares au contenu. SHA-256 detecte les alterations de contenu ; ce n'est pas une signature contre un administrateur capable de reecrire contenu et empreinte dans la base.

## Transactions et idempotence

Ordre : projet -> ressources partagees triees -> preview -> nouveau scenario. Le verrou projet rejoint le protocole existant des mutations du catalogue et des certifications ; les verrous de ressources couvrent les mises a jour de preuves globales depuis un autre projet. Aucun verrou n'entoure l'appel Ollama.

Le preview est lu avec FOR UPDATE et consomme par un UPDATE conditionnel. Les insertions du scenario, de la version 1 DRAFT, de la provenance et la consommation partagent la meme transaction. Toute exception d'execution annule les ecritures. Une contrainte UNIQUE sur preview_id dans la provenance empeche une deuxieme version issue du meme preview.

Le hash d'idempotence comprend projet, preview, identite et origine de l'auteur, nom et description canoniques. Une repetition identique, toujours autorisee et sur un projet actif, retourne les identifiants existants, meme apres expiration du preview ou de V4. Elle ne cree rien et ne revalide pas V4. Une repetition differente retourne 409 PREVIEW_ALREADY_CONSUMED. Un autre auteur est refuse en 403. Un preview absent ou d'un autre projet est refuse en 404, un preview expire non consomme en 410, les autres incoherences en 409.

## Schema et compatibilite

Seule V9__add_deterministic_draft_previews.sql est ajoutee ; les migrations V1 a V8 restent intactes.

- Source et SHA-256 deviennent nullables conjointement uniquement pour DRAFT. Les DRAFT historiques avec source restent acceptes.
- PUBLISHED exige toujours source, hash valide et metadonnees de publication ; le trigger d'immuabilite existant demeure.
- test_robot_plan_preview conserve le contenu canonique, son empreinte, l'auteur, l'expiration et le resultat de consommation.
- test_robot_scenario_provenance conserve durablement les preuves et lie une version a un unique preview. Les FK composites interdisent les liens entre projets.
- Aucun nettoyage automatique ni suppression des previews n'est introduit. La provenance reference le preview : une politique de retention/purge devra etre decidee avant un nettoyage futur.

La creation historique conserve sa generation de source et son contrat. La publication historique d'un nouveau DRAFT sans source retourne SCENARIO_DRAFT_SOURCE_NOT_GENERATED avant toute generation ou publication. L'execution continue d'exiger PUBLISHED. Le type Angular des champs source est elargi a string|null ; aucun bouton de mutation du mock n'est active dans l'interface existante.

## Inventaire de cette sous-phase

Nouveaux fichiers Java principaux :

- project/security : ActorIdentity.java, CurrentActorProvider.java, ProjectAuthorizationService.java, LocalDraftSecurity.java.
- robot/preview : PreviewException.java, PreviewCodec.java, PreviewEvidence.java, StoredPreview.java, RobotPlanPreviewRepository.java, PreviewValidationService.java, RobotPlanPreviewService.java, DraftScenarioCreationService.java, RobotPlanPreviewController.java, RobotPlanPreviewExceptionHandler.java.

Fichiers existants modifies : TestSpecificationAnalysisService.java, RobotScenarioManagementService.java, RobotScenarioManagementServiceTest.java, EduPilot-test-web/src/app/core/models/persisted-robot-scenario.models.ts.

Tests ajoutes : PreviewFixtures.java, DraftScenarioCreationServiceTest.java, LocalDraftSecurityTest.java, RobotPlanPreviewServiceTest.java, RobotPlanPreviewControllerTest.java, PreviewPostgresIntegrationTest.java.

Migration ajoutee : V9__add_deterministic_draft_previews.sql. Document ajoute : ce fichier.

## Validation et preparation 6.3.5-B

Les tests unitaires et HTTP utilisent des mocks pour les infrastructures. Ils couvrent creation, expiration, alterations, versions, traces, auteur, autorisations, idempotence et compatibilite de publication. Les tests V4 existants restent utilises pour les signatures et attestations.

PreviewPostgresIntegrationTest est compile mais desactive par defaut via la propriete edupilot.phase635b. Il construit lui-meme sa datasource depuis un PostgreSQLContainer : aucune URL de base de travail n'est acceptee. Il prepare migration V8 -> V9 avec DRAFT historique, contraintes de source/publication, rollback apres insertions et apres consommation, concurrence/idempotence et attente des verrous de ressources. Son catalogue est simule ; les preuves cryptographiques et la course complete avec les mutations administratives devront aussi etre exercees en 6.3.5-B.

Commande reservee a une autorisation ulterieure de 6.3.5-B :

```powershell
mvn "-Dedupilot.phase635b=true" "-Dtest=PreviewPostgresIntegrationTest,CertificationRepositoryPostgresIntegrationTest,RobotScenarioPersistenceRepositoryPostgresIntegrationTest" test
```

Les migrations n'ont pas ete appliquees a une base de travail. Aucun deploiement, appel Ollama reel, commit ou push ne fait partie de cette sous-phase.

## Resultats executes pour 6.3.5-A

- `mvn -q -DskipTests compile` : succes, Java 21.
- Batterie finale ci-dessous : 204 tests dans 17 classes, 0 echec, 0 erreur, 0 ignore ; inclut 1 test de chargement Spring avec Flyway desactive et URL de test sur le port local 1.
- Les quatre nouvelles classes unitaires/HTTP totalisent 46 tests ; un test supplementaire est ajoute dans RobotScenarioManagementServiceTest pour le refus de publication sans source.
- `git diff --check` : succes.
- Verification TypeScript non executee : node_modules/typescript/bin/tsc absent ; aucune installation de dependances entreprise.
- Tests PostgreSQL/Testcontainers non executes, y compris certification et persistence historiques. Les cinq tests prepares dans PreviewPostgresIntegrationTest sont compiles et reserves a 6.3.5-B.

```powershell
mvn -q "-Dtest=DraftScenarioCreationServiceTest,LocalDraftSecurityTest,RobotPlanPreviewServiceTest,RobotPlanPreviewControllerTest,RobotScenarioManagementServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,DeterministicRobotPlanAssemblerTest,CertifiedCatalogEligibilityServiceTest,RobotScenarioControllerTest,RobotScenarioGenerationServiceTest,BusinessToRobotMappingServiceTest,BusinessUnderstandingValidatorTest,RobotCapabilityRegistryTest,ProjectRobotCatalogServiceTest,RobotPlanValidatorTest,RobotRunnerContextTest" test
```

Une compilation intermediaire des tests PostgreSQL prepares a signale une ambiguite de surcharge AssertJ avec TransactionTemplate.execute ; les types generiques explicites ont corrige ce probleme avant la batterie finale.

Recommandation : GO pour autoriser 6.3.5-B sur une base Testcontainers ephemere. La concurrence, les verrous, le rollback et la migration SQL ne sont pas declares valides sur PostgreSQL avant cette execution. Aucun passage en production n'est valide par les seuls tests unitaires.

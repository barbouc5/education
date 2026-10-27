# P3.7 — Conception logique et certification physique V4

## Comportement livré

Le nouveau parcours déterministe utilise une admissibilité de conception indépendante de l’admissibilité technique : découverte → Preview → DRAFT → revue et validation métier. Une attestation V4 absente, expirée ou invalide ne bloque pas ce parcours logique. Aucun client Runner ou Ollama n’est appelé par ces opérations.

`DesignCatalogService.loadRequiredForDesign` exige un projet actif autorisant Robot, une validation logique explicite de la version courante, `design_enabled`, un catalogue actif non vide et une configuration logique toujours valide. Les permissions, les verrous projet/ressources, le mapping serveur et la reconstruction du plan restent obligatoires. Les ressources/mots-clés « actifs » désignent ici les déclarations sélectionnées, pas une certification physique.

Le compteur `configuration_version` reste partagé : une modification de métadonnées du projet peut donc encore produire `CATALOG_VALIDATION_OBSOLETE`. Il faut revalider explicitement la configuration courante via POST `/robot-catalog/validate`, sans Runner. Les mutations du catalogue et la désactivation retirent l’admission de conception. La validation logique explicite la rétablit si la configuration est valide ; elle n’active pas techniquement le catalogue.

## États et frontières

| Dimension | États / décision |
| --- | --- |
| Activation historique | `ACTIVE` / catalogue inactif, inchangée |
| Conception | `DESIGN_READY`, ou diagnostic logique précis (`CATALOG_VALIDATION_MISSING`, `CATALOG_VALIDATION_OBSOLETE`, `CATALOG_DESIGN_DISABLED`, configuration invalide…) |
| Technique | GET `/eligibility` existant, `EXECUTABLE` uniquement si tous les contrôles V4 actuels passent |
| Scénario | DRAFT et validation métier indépendants de V4 pour les nouvelles preuves ; préparation technique, publication puis admission à l’exécution exigent toujours V4 |

L’interface présente « Conception disponible » séparément de l’activation et de « Certification physique expirée ». Les erreurs réseau ne deviennent jamais une admissibilité implicite. Les messages d’indisponibilité du Runner restent factuels, sans présumer une désactivation volontaire.

La préparation du code Robot est une opération technique. `DeterministicScenarioVerifier.verify` et `verifyPublished` gardent le contrôle V4 strict. Seuls `verifyForBusiness` et sa revérification utilisent l’admissibilité logique pour le schéma 2. Les services de publication et d’exécution ne sont pas assouplis. Une préparation technique explicite réactive aussi un catalogue dont l’activation précède la dernière validation logique.

## Preuve de conception

Les nouvelles Previews déterministes émettent une preuve authentifiée de schéma **2**. Le snapshot `LogicalCatalogSnapshot` canonique contient projet/version, profil, déclarations des ressources et mots-clés avec arguments. Les ressources et mots-clés sont ordonnés de façon déterministe. Les SHA physiques, dates de certification et indicateurs d’activation ne font pas partie de cette identité logique.

Le hash SHA-256 du snapshot et le HMAC existant de la preuve lient le contexte projet/acteur, la définition structurée, les versions registre/règles, le mapping et le plan reconstruit. Les champs de certification sont nuls au schéma 2. Cela atteste une conception issue des déclarations autorisées ; cela ne prouve ni l’existence ni le contenu physique actuel des fichiers.

Les changements logiques ou de version invalident l’utilisation courante de la preuve. Une certification ultérieure compatible peut autoriser préparation/publication/exécution sans réécrire la preuve logique. Les modifications physiques restent contrôlées par V4, SHA-256, le manifeste et les protections d’exécution existantes.

Les preuves de schéma **1** conservent exactement leur forme canonique, leur HMAC et leurs contrôles historiques. Le nouveau champ absent est exclu de leur sérialisation. Aucune migration de preuve ou nouvelle signature implicite. Les anciens DRAFT et le parcours IA restent soumis à leurs contrats historiques ; créer une nouvelle Preview est nécessaire pour bénéficier du nouveau contrat logique. Les TTL Preview et V4 restent inchangés. Une Preview expirée non consommée ne peut pas créer de DRAFT ; une preuve déjà consommée reste une provenance historique vérifiable. Les anciennes clés HMAC doivent être conservées selon la politique de rotation existante.

## Contrats API

Tous les chemins ci-dessous sont préfixés par `/api/test-projects/{projectId}`.

| Méthode / chemin | Changement |
| --- | --- |
| GET `/robot-catalog/design-eligibility` | Nouveau GET protégé par PROJECT_ACCESS. DTO existant : projectId, configurationVersion, eligible, status, message. 200 / `DESIGN_READY` ou 409 / diagnostic logique précis. |
| GET `/robot-catalog/eligibility` | Contrat technique existant conservé, lu séparément par Angular. |
| POST `/robot-catalog/validate` | Validation logique explicite autorisant aussi la conception ; permissions/version attendue inchangées. |
| GET `/deterministic-capabilities` | Même DTO ; admission logique sans certification. |
| POST `/deterministic-previews` | Même requête/reçu ; preuve persistée de schéma 2. |
| POST `/scenarios/from-deterministic-preview` | Même contrat/idempotence ; schéma 2 contrôlé logiquement, schéma 1 historique préservé. |
| GET `/scenarios/{scenarioId}/versions/{versionId}/business-validation/content` | La branche déterministe transporte `generationMode: DETERMINISTIC` et `deterministicProvenance` (schéma 1 ou 2) ; `provenance` IA absente/nulle. Angular vérifie les deux branches. |
| POST `/scenarios/{scenarioId}/versions/{versionId}/business-validation` | Même contrat ; validation logique pour schéma 2, hash et permissions inchangés. |
| Provenance historique | Le lecteur existant authentifie aussi le schéma 2 sans exiger une attestation courante. |
| Préparation source / publication / exécution | Contrats et contrôles techniques V4 conservés. |

## Migration et validation opérationnelle

`V13__separate_catalog_design_admission.sql` est **créée uniquement, non exécutée**. Lors d’un futur déploiement autorisé, elle ajoutera `design_enabled BOOLEAN NOT NULL DEFAULT FALSE`. Elle activera la conception uniquement pour les profils auparavant activés, configurés et validés pour la version courante. Les autres nécessiteront une validation logique explicite. Aucune preuve, attestation ou donnée scénario n’est réécrite. L’application modifiée nécessite cette colonne : ne pas déployer son backend avant la migration coordonnée.

Aucun environnement Docker, volume, projet historique ou jeu de données PostgreSQL n’a été modifié. Aucun déploiement n’a été lancé.

## Régressions couvertes et limites

Les tests de services utilisent le vrai mapping, l’assemblage et le HMAC avec des dépôts simulés. Ils couvrent le parcours logique complet pour une certification absente, expirée ou invalide, l’idempotence DRAFT, la revue/validation métier et la lecture de provenance, sans interaction avec le dépôt de certification ou le contrôle technique. Ils vérifient les refus techniques puis le parcours préparation/publication/admission après admission V4 compatible, sans modification de preuve. La vérification V4 elle-même est couverte par les tests existants ; le test de parcours simule sa décision.

Autres régressions : permissions refusées, altération HMAC, changement de configuration/snapshot, validation logique absente/obsolète/désactivée, identité logique indépendante des SHA physiques, expiration Preview, preuve historique avec son HMAC original, affichage des états séparés et contrats Angular incohérents refusés.

Les tests PostgreSQL/Testcontainers, l’application réelle de Flyway, les courses transactionnelles sur une base réelle, le navigateur E2E avec sentinel et l’exécution Robot réelle n’ont pas été lancés. Le parcours sans Runner est validé au niveau des services et des composants Angular, pas par un déploiement E2E. La séparation ultérieure des compteurs de versions n’est pas incluse.

## Résultats des vérifications

- Backend Java 21 / Maven hors intégrations PostgreSQL/Docker : **577 tests, 0 échec, 0 erreur, 0 ignoré**, sur 68 classes. Commande : `mvn -o -q -f EduPilot-ai/pom.xml '-Dtest=!**/*IntegrationTest,!**/*PostgresTest,!**/RunnerAiCryptographicInteropTest' test`.
- Après la dernière correction de libellé API, compilation backend et relance ciblée : **26 tests réussis** (`ScenarioPublicationServiceTest` et `LogicalDesignWorkflowTest`).
- Angular `npm run test:unit` : succès. D1 132/132 ; D2 57 réussis et 1 ignoré ; formulaire déterministe 11/11 ; catalogue 14/14 ; D3 53/53 ; D4 62/62 ; D5 47/47 ; D6 11/11 ; les scripts modèles/exécution/comparaison passent également.
- Après ajout de deux diagnostics logiques : `npm run test:workbench` relancé avec succès ; formulaire **13/13**, catalogue **14/14**, D2 toujours 57 réussis / 1 ignoré. Le test déjà ignoré concerne le sélecteur de projet vide du Workflow Center ; il reste une limite de couverture.
- Build Angular production `npm run build` : succès ; avertissements de fichiers TypeScript inclus mais inutilisés.
- Les outils npm utilisent les binaires Linux de même version déjà présents dans un cache local, sans installation ni modification de dépendances.
- Vérification des espaces via `git diff --check` : succès.

## Fichiers de cette évolution

La liste ci-dessous compare les fichiers à leur état au début de cette intervention ; les autres modifications préexistantes du workspace n’y figurent pas.

- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/controller/DesignCatalogEligibilityController.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/repository/RobotCatalogAdminWriteRepository.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/admin/service/LocalDemoCatalogPreparationService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/project/DesignCatalogService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/project/LogicalCatalogSnapshot.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/project/ProjectRobotProfileRepository.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicDraftScenarioCreationService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicDraftScenarioExceptionHandler.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicPreviewEvidence.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicPreviewExceptionHandler.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicPreviewProofVerifier.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicPreviewSemanticValidator.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/DeterministicPreviewService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/PreviewValidationService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/preparation/DeterministicScenarioVerifier.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/preparation/ScenarioBusinessValidationService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/preparation/ScenarioPreparationExceptionHandler.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/specification/DeterministicCapabilityDiscoveryService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/specification/DeterministicCapabilityExceptionHandler.java`
- `EduPilot-ai/src/main/resources/db/test-platform/V13__separate_catalog_design_admission.sql`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/catalog/admin/controller/DesignCatalogEligibilityControllerTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/catalog/admin/repository/RobotCatalogAdminWriteRepositoryTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/catalog/admin/service/LocalDemoCatalogPreparationServiceTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/catalog/project/DesignCatalogServiceTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/DeterministicPreviewProofVerifierTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/DeterministicPreviewSemanticValidatorTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/DeterministicPreviewServiceTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/LogicalDesignWorkflowTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/specification/DeterministicCapabilityDiscoveryServiceTest.java`
- `EduPilot-test-web/src/app/core/models/robot-scenario-workflow.models.ts`
- `EduPilot-test-web/src/app/core/services/project-robot-catalog.service.ts`
- `EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.component.ts`
- `EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.spec-runner.ts`
- `EduPilot-test-web/src/app/features/scenario-library/business-review.component.ts`
- `EduPilot-test-web/src/app/features/scenario-library/business-review.contract.ts`
- `EduPilot-test-web/src/app/features/scenario-library/business-review.spec-runner.ts`
- `EduPilot-test-web/src/app/features/scenario-library/business-review.state.ts`
- `EduPilot-test-web/src/app/features/scenario-workbench/deterministic-scenario-form.component.ts`
- `EduPilot-test-web/src/app/features/scenario-workbench/deterministic-scenario-form.spec-runner.ts`
- `docs/p37-logical-design.md`

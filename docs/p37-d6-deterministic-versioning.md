# P3.7 / D6 — Nouvelle version issue d'une prévisualisation déterministe

## Résultat et contrat

Nouvelle route backend, sans modification du contrat de création de scénario :

```http
POST /api/test-projects/{projectId}/scenarios/{scenarioId}/versions/from-deterministic-preview
Content-Type: application/json

{
  "previewId": "<UUID de la nouvelle prévisualisation>",
  "baseVersionId": "<UUID de la version historique>",
  "businessDescription": "Description métier de la nouvelle version"
}
```

Les deux UUID sont obligatoires ; la description est non vide, limitée à 4 000
caractères puis normalisée comme dans le parcours existant. Tous les champs
supplémentaires sont refusés, notamment plan, source, acteur, rôle, nom du scénario
et version de catalogue. Les en-têtes d'identité client sont également refusés.
L'acteur vient du fournisseur serveur et doit avoir PROJECT_ACCESS et CREATE_DRAFT.

HTTP 200, première création comme répétition identique :

```json
{"scenarioId":"<scénario existant>","versionId":"<nouvelle version>","versionNumber":2,"publicationStatus":"DRAFT"}
```

Le numéro n'est 2 que si V1 est encore la dernière version. Il est toujours
alloué par le serveur sous verrou. La réponse d'une reprise indique le statut
courant de la version déjà créée, comme l'ancienne API.

`POST .../scenarios/from-deterministic-preview` conserve son DTO, ses codes HTTP,
son service et son calcul d'idempotence. Le parcours historique de duplication
conserve aussi son contrôle SCENARIO_CATALOG_VERSION_STALE : aucun contournement
n'a été introduit dans ce parcours.

## Création et idempotence

Le service dédié `DeterministicDraftVersionCreationService` :

1. Autorise l'acteur et valide les métadonnées.
2. Verrouille projet et ressources via PreviewValidationService, puis scénario
   et version source via ScenarioPreparationRepository.
3. Vérifie les appartenances projet/scénario et le statut ACTIVE du scénario.
   Une version possède un statut de publication, pas un statut ACTIVE : une
   source DRAFT ou PUBLISHED est admissible comme référence de filiation.
4. Verrouille la prévisualisation du projet.
5. Si elle est consommée, revérifie son authenticité, son acteur, le hash de
   commande, le scénario résultat, la version résultat et la filiation. Une
   commande identique retrouve la même version. Un autre corps, scénario, base
   ou type d'opération est refusé. Une filiation manquante ferme la reprise.
6. Sinon, réutilise DeterministicPreviewProofVerifier et
   DeterministicPreviewSemanticValidator : HMAC, clé connue, projet, acteur,
   expiration, catalogue courant, registre/règles, reconstruction du mapping
   et du plan. Les contrôles sont répétés avant écriture, comme l'ancien service.
7. Crée uniquement une DRAFT : plan vérifié, configuration courante, source et
   empreinte de source nulles. Le nom du scénario existant reste inchangé.
8. Insère sa provenance propre et sa filiation, puis consomme la prévisualisation.

Ces opérations appartiennent à la même transaction Spring. Un échec, y compris
lors de la consommation finale, annule version, provenance et filiation.

Le hash de commande contient un discriminant DETERMINISTIC_VERSION, projet,
scénario, prévisualisation, baseVersionId, acteur serveur et description
normalisée. Il ne peut pas être confondu avec la commande de création d'un
nouveau scénario. La vérification d'une reprise consommée ne redemande ni une
nouvelle preuve non expirée ni le catalogue courant ; elle ne crée rien. Les
permissions et le statut actif du scénario restent exigés.

La base historique est une filiation, pas un contenu copié. Sa configuration
peut donc être 4 tandis que la preuve et la nouvelle version utilisent 5.
Plusieurs prévisualisations distinctes peuvent produire V2, V3, etc. avec V1
comme base commune. La prévisualisation reste consommable une seule fois.

Les schémas de preuve existants sont conservés : schéma 2 vérifié contre le
catalogue logique courant ; schéma 1 avec ses contrôles physiques et sa référence
à la certification. La préparation, la publication et l'admission à l'exécution
continuent à utiliser DeterministicScenarioVerifier et les contrôles V4 actuels.
Aucune approbation, préparation ou publication de V1 n'est copiée vers V2.

## Ordre des verrous et concurrence

| Parcours | Ordre pertinent |
|---|---|
| Nouvelle version déterministe | projet FOR UPDATE → ressources actives FOR SHARE triées → scénario FOR UPDATE → base FOR UPDATE → prévisualisation FOR UPDATE → allocation sous le verrou du scénario déjà détenu |
| Validation métier / préparation / admission | même préfixe projet → ressources → scénario → version, puis provenance/prévisualisation FOR SHARE |
| Création déterministe d'un nouveau scénario | projet → ressources → prévisualisation → scénario NOUVELLEMENT créé ; aucune attente sur un scénario existant |
| Allocation historique | scénario FOR UPDATE → calcul MAX+1 → insertion de version ; pas de demande ultérieure de verrou de prévisualisation |
| Archivage | UPDATE du scénario ; pas de demande ultérieure de verrou de projet ou prévisualisation |

Les appels utilisant le projet comme verrou initial sont sérialisés pour ce
projet. Le verrou de scénario protège l'allocation contre les autres parcours,
et UNIQUE(scenario_id, version_number) reste la dernière barrière multi-réplicas.
La migration n'ajoute pas de trigger prenant un verrou dans l'ordre inverse :
son contrôle d'appartenance lit les versions déjà protégées par l'appelant.

Les tests utilisent deux connexions PostgreSQL et des barrières/latches, avec
attentes bornées : même preuve/même commande, même preuve/commandes différentes,
preuves distinctes/même base, ancien/nouveau parcours, revue métier concurrente,
allocation historique concurrente et archivage concurrent.

## Migration additive V15

`V15__add_deterministic_version_lineage.sql` ajoute seulement :

- `test_robot_scenario_version_lineage`, avec version créée comme clé primaire,
  projet, scénario, base_version_id, request_hash et created_at ;
- clés étrangères restrictives vers scénario et versions, index de la base ;
- contrôle de même projet et même scénario pour les deux versions ;
- contrôle d'antériorité du numéro source, empêchant les cycles ;
- trigger refusant toute modification ou suppression de filiation.

Aucun backfill, aucune mise à jour de version historique, aucune modification de
signature, attestation, compteur, audit ou fichier publié. Le repository permet
une lecture de filiation ciblée projet/scénario/version et vérifie cette ligne
lors des reprises idempotentes. Aucune API GET supplémentaire n'est introduite.

Lecture de filiation possible après mise en service autorisée, sans écriture :

```sql
SELECT version_id, base_version_id, created_at
FROM edupilot_test.test_robot_scenario_version_lineage
WHERE project_id = '00000000-0000-0000-0000-000000000001'
  AND scenario_id = '573d0e0a-248c-4f66-bf9f-edbf86292302'
ORDER BY created_at, version_id;
```

## Fichiers de cette intervention

Nouveaux fichiers de production, dans `EduPilot-ai` :
- `robot/preview/DeterministicVersionDraftRequest.java` ;
- `robot/preview/DeterministicDraftVersionController.java` ;
- `robot/preview/DeterministicDraftVersionCreationService.java` ;
- `robot/preview/DeterministicVersionLineageRepository.java` ;
- migration Flyway V15.

Adaptations ciblées :
- `DeterministicDraftScenarioController` : partage du rejet des en-têtes d'identité,
  sans changer la route ou le contrat historique ;
- `DeterministicDraftScenarioExceptionHandler` : même traduction d'erreur pour
  le nouveau contrôleur ;
- `AdminMutationFilter` : exception locale limitée au POST de la route exacte,
  uniquement lorsque l'identité locale simulée est explicitement activée dans
  les profils autorisés. Publication et autres écritures restent protégées.

Tests nouveaux : `DeterministicDraftVersionControllerTest`,
`DeterministicDraftVersionCreationServiceTest`,
`DeterministicVersionPostgresIntegrationTest`.
Le test PostgreSQL V14 est borné explicitement à V14 pour continuer à tester
cette migration indépendamment de l'arrivée de V15. Les autres modifications
préexistantes du workspace sont conservées.

## Validation et limites

Les sources sont compilées et testées dans une copie temporaire :
`/tmp/edupilot-deterministic-version-ai-i_o0ziyi` (Java 21, Maven 3.9.11).
Les tests PostgreSQL sont exécutés sur PostgreSQL natif 16.4 éphémère, sans
Docker, sur 127.0.0.1:55441, avec deux bases dédiées et initialement vides.
Chaque test d'intégration exige une option système explicite, un nom de base
réservé et refuse un schéma applicatif préexistant. Aucun accès à PostgreSQL P3.7.

La fixture historique V1 est construite par le parcours déterministe existant,
avec HMAC réel, approbation, génération et publication de fichier dans un
répertoire temporaire. Des attestations synthétiques signées Ed25519 sont
insérées uniquement pour les fixtures isolées ; aucun endpoint de certification,
activation ou exécution Runner n'est appelé. Le TTL de fixture est 10 jours,
et le TTL/configuration P3.7 n'est pas modifié.

Le test compare toutes les lignes historiques avant/après migration V15. Après
chaque cas, il compare V1, sa preuve consommée, ses audits, les attestations et
les octets de son artefact publié. Une nouvelle version de fixture suit aussi
le cycle métier → préparation → publication → admission, sans appeler de service
de lancement : la table des exécutions reste vide.

Aucune modification Angular n'est nécessaire pour exposer cette API ; aucun
nouveau bouton n'est livré. La validation navigateur/Docker P3.7 restera distincte
des tests sandbox. La mise en service devra appliquer V15 avant d'utiliser le
nouveau service et nécessitera un accord séparé. Les FK nécessitent des verrous
DDL usuels sur les tables référencées : prévoir une fenêtre adaptée.

Arrêt après implémentation, tests et revue. Aucun déploiement Compose, aucune
migration P3.7, aucune modification du statut réel de V1, aucune certification
ou activation de catalogue et aucune exécution Robot effectués.

## Résultats des tests — 30 octobre 2026

Commande exacte exécutée dans la sandbox :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -f /tmp/edupilot-deterministic-version-ai-i_o0ziyi/pom.xml -Dtest=DeterministicDraftVersionControllerTest,DeterministicDraftVersionCreationServiceTest,DeterministicDraftScenarioControllerTest,DeterministicVersionPostgresIntegrationTest,ProjectRevisionPostgresIntegrationTest,AdminMutationFilterTest,ProjectAccessGuardTest,LocalDraftSecurityTest,CertificationVerifierTest,RestTemplateRobotRunnerClientTest,DeterministicPreviewSemanticValidatorTest,DeterministicPreviewProofVerifierTest,DeterministicPreviewServiceTest,DeterministicPreviewControllerTest,LogicalDesignWorkflowTest,ScenarioPreparationServiceTest,ScenarioPreparationAuditServiceTest,ScenarioPublicationServiceTest,ScenarioExecutionAdmissionServiceTest,VersionedRobotExecutionServiceTest,VersionedRobotExecutionControllerTest,ProjectRobotCatalogServiceTest,CertifiedCatalogEligibilityServiceTest -Dedupilot.deterministic-version.jdbc-url=jdbc:postgresql://127.0.0.1:55441/edupilot_deterministic_version_test -Dedupilot.project-revision.jdbc-url=jdbc:postgresql://127.0.0.1:55441/edupilot_project_revision_test test
```

| Périmètre | Tests | Échecs / erreurs / ignorés |
|---|---:|---|
| Nouveau contrôleur HTTP | 17 | 0 / 0 / 0 |
| Nouveau service : autorisation, métadonnées et ordre des verrous | 3 | 0 / 0 / 0 |
| Nouvelle intégration PostgreSQL, dont migration V15 et concurrence | 22 | 0 / 0 / 0 |
| Régression PostgreSQL de la migration V14 | 8 | 0 / 0 / 0 |
| Contrats existants, sécurité, preuves, préparation, publication et admission | 242 | 0 / 0 / 0 |
| **Total** | **292** | **0 / 0 / 0** |

`BUILD SUCCESS`, durée Maven 1 min 26 s. Journal sandbox :
`/tmp/edupilot-deterministic-version-final.log`.
`git diff --check -- EduPilot-ai docs` : réussi ; avertissement Git de
normalisation CRLF sur un test préexistant, sans erreur de whitespace.
Le serveur PostgreSQL temporaire a été arrêté après les tests.

Les contrôles de conservation portent sur les fixtures isolées, pas sur une
inspection de la base réelle P3.7. La validation de mise en service et le
parcours navigateur restent à réaliser séparément, après autorisation.

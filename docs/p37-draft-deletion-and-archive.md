# P3.7 — Suppression des brouillons et archivage des scénarios protégés

## Politique livrée

| Situation constatée côté serveur | Suppression physique | Retrait du travail actif |
|---|---|---|
| Scénario jamais validé, aucune dépendance protégée | Scénario et versions supprimables | Suppression définitive du brouillon |
| Version DRAFT indépendante, parent jamais validé | Version supprimable, autres versions conservées | Numérotation V16 conservée |
| Provenance et consommation D6 exclusivement rattachées au brouillon | Nettoyées dans la même transaction | Aucun archivage ni tombstone |
| Simple référence à une configuration certifiée V4 | Ne bloque plus le brouillon | Configuration, ressources et certification conservées |
| Validation métier persistée sur une version quelconque du parent | Toutes les versions du parent protégées, même DRAFT | Archivage du parent ACTIVE |
| Filiation V15, comme source ou version dérivée | Refus explicite | Archivage possible du parent ACTIVE |
| Préparation, publication durable, version publiée, exécution ou rapport | Refus explicite | Archivage possible du parent ACTIVE |
| Lien D6 incohérent ou partagé avec une autre version | Refus du nettoyage | Aucune suppression des preuves externes |
| Permissions ou jeton absents | Refus par les contrôles existants | Aucune élévation de droits |

Le statut DRAFT seul ne vaut jamais autorisation. La validation historique est
recherchée par projet et scénario dans `test_robot_business_validation`, y compris
lorsqu'une seule version non validée est ciblée. Les protections des projets et du
catalogue ne sont pas assouplies.

Un scénario comme P38 est désormais admissible si ses seules dépendances sont sa
provenance D6, sa prévisualisation consommée et une configuration certifiée. Son
admissibilité réelle reste déterminée par le serveur après reconstruction ; P38
n'a été ni consulté dans la base P3.7 ni supprimé pendant cette intervention.

## Nettoyage D6 et intégrité PostgreSQL

1. Vérification PROJECT_ACCESS puis verrou projet, scénario et versions.
2. Lecture/verrouillage des provenances et prévisualisations consommées. Leur
   contenu fait partie de l'empreinte de confirmation.
3. Recherche des validations historiques et des dépendances protégées ; contrôle
   du rattachement exclusif projet/scénario/version des données D6.
4. Après confirmation du nom exact et de l'empreinte : suppression des lignes
   `test_robot_scenario_provenance` des seules versions ciblées.
5. Suppression de leurs lignes consommées `test_robot_plan_preview`, puis des
   versions `test_robot_scenario_version` et, si demandé, du parent
   `test_robot_scenario`.

Toutes ces opérations partagent une transaction. Toute erreur FK, tout conflit
ou toute autre erreur provoque un rollback, y compris du nettoyage D6. Aucun
trigger n'est désactivé. Aucune suppression en cascade nouvelle n'est introduite.
Les prévisualisations indépendantes et les données d'autres scénarios restent
intactes. Aucun enregistrement de suppression métier, archive ou tombstone de
brouillon n'est créé ; le journal applicatif nominatif de suppression des
scénarios/versions a été retiré. Les journaux techniques d'infrastructure ne sont
pas manipulés.

L'idempotence de création reste inchangée tant que le brouillon existe. Après
suppression, les services de création refusent l'ancien `previewId` avec
`404 PREVIEW_NOT_FOUND`. Une nouvelle prévisualisation permet une nouvelle
création. Le compteur technique V16 d'un parent survivant n'est pas remis à zéro.

Les triggers et FK immuables V10/V11/V15 restent inchangés. Les attestations V4 ne
sont jamais supprimées par le nettoyage d'un scénario.

## Archivage et admissions

L'endpoint existant `POST /api/test-projects/{projectId}/scenarios/{scenarioId}/archive`
est réutilisé. Il revérifie les conditions sous les mêmes verrous que la
suppression. Un brouillon jetable n'est pas transformé en archive ; un scénario
ACTIVE protégé peut être archivé. Répéter l'archivage d'un parent déjà archivé
reste sans effet supplémentaire.

L'état `ARCHIVED` interdit :

- La création d'une version, y compris via l'ancien parcours.
- La validation métier et la préparation Robot, avant même un résultat idempotent.
- Une nouvelle demande de publication, y compris historique/ancienne API.
- Les nouvelles exécutions et les rejeux, avec contrôle atomique avant la
  persistance de la demande STARTING.

L'ordre des verrous reste projet puis scénario. Aucun verrou/transaction n'est
maintenu pendant les échanges Runner ou les écritures physiques de publication.
Une exécution déjà admise peut recevoir son identifiant Runner et terminer après
archivage. Une publication V11 déjà réservée par l'appel en cours peut finir :
seul ce chemin interne peut revérifier un brouillon archivé, et toutes les autres
preuves, empreintes, validations et vérifications V4 restent obligatoires. Un
nouvel appel de publication sur le parent archivé est refusé, même pour une
opération antérieure. Les GET de versions, provenance, audits, opérations,
historiques et rapports restent accessibles sous les autorisations existantes.

## API et Angular

Les routes DELETE et leurs confirmations sont conservées. Le DTO existant
`DeletionService.Options` reçoit le booléen additif `archivable`, utilisé sur les
scénarios ; `allowed`, `blockers` et `token` restent inchangés. Aucun nouvel
endpoint n'est nécessaire.

Dans `/scenarios` :

- Corbeille rouge uniquement après admissibilité serveur, tooltip
  « Supprimer définitivement ce brouillon ».
- Corbeille grisée et motifs réels pour les éléments protégés ; nouvelle
  vérification avant confirmation, puis revérification transactionnelle au DELETE.
- Icône d'archivage distincte lorsque le backend confirme `archivable`, nouvelle
  vérification avant dialogue, confirmation explicite, doubles soumissions bloquées,
  annulation sans écriture et toast après réponse serveur.
- Filtre Actifs / Archivés / Tous, Actifs par défaut. Les compteurs de filtres
  respectent ce périmètre. Un lien direct vers un scénario archivé permet sa
  consultation et celle de ses preuves. Les outils de validation/publication/
  exécution existants respectent déjà l'état ACTIVE.
- Relecture de la liste après archivage ; filtres et contexte projet conservés.

Les vues Projets et Catalogue ne sont pas modifiées.

## Fichiers de cette intervention

Backend, sous `EduPilot-ai/src/main/java/com/scholarmba/ai/` :

- `cleanup/DeletionService.java`
- `cleanup/DeletionController.java`
- `robot/scenario/persistence/RobotScenarioPersistenceRepository.java`
- `robot/scenario/preparation/DeterministicScenarioVerifier.java`
- `robot/scenario/publication/ScenarioPublicationService.java`
- `robot/scenario/service/RobotScenarioManagementService.java`

Tests backend, sous `EduPilot-ai/src/test/java/com/scholarmba/ai/` :

- `cleanup/DeletionPostgresIntegrationTest.java`
- `robot/preview/ScenarioPreparationServiceTest.java`
- `robot/preview/ScenarioPublicationServiceTest.java`
- `robot/scenario/service/RobotScenarioManagementServiceTest.java`

Angular, sous `EduPilot-test-web/src/app/` :

- `features/scenarios/scenario-archive-action.component.ts` (nouveau)
- `features/scenarios/scenario-workflow-card.component.ts`
- `features/scenarios/scenario-workflow-center.component.ts`
- `features/scenario-workbench/scenario-workbench.spec-runner.ts`
- `shared/ui/deletion.service.ts`
- `shared/ui/ui.spec-runner.ts`

Documentation : ce fichier. Aucune migration ajoutée ou modifiée, V16/V17 conservées.
Les modifications antérieures présentes dans l'arbre de travail sont préservées.

## Vérification automatisée

Sources copiées dans `/tmp/edupilot-v17/check` pour employer les dépendances Linux
existantes, sans modifier le `node_modules` Windows du dépôt. Tests SQL sur un
PostgreSQL natif temporaire, port explicitement imposé 55479, bases neuves à noms
aléatoires ; aucune connexion à P3.7. Aucun conteneur ni test Robot lancé.

Commande backend (Java 21) :

```bash
mvn -Dtest=DeletionControllerTest,DeletionPostgresIntegrationTest,CreatorPermissionsPostgresIntegrationTest,CreatorProjectPermissionsTest,AdminMutationFilterTest,LocalDraftSecurityTest,ScenarioPublicationServiceTest,ScenarioPreparationServiceTest,CertificationVerifierTest,RobotCatalogCertificationServiceTest,RobotScenarioManagementServiceTest,VersionedRobotExecutionServiceTest,DeterministicDraftVersionCreationServiceTest,DeterministicPreviewProofVerifierTest,DeterministicPreviewSemanticValidatorTest,DraftScenarioCreationServiceTest,LogicalDesignWorkflowTest,ScenarioPreparationAuditServiceTest,ScenarioProvenanceServiceTest -Dedupilot.deletion.scratch-port=55479 test
```

Résultat : **346 tests réussis, aucun échec ni test ignoré**, dont 36 tests de
suppression PostgreSQL et 14 tests PostgreSQL de permissions V17. Couverture des
créations réelles IA/D6, idempotence, ancien preview refusé, recréation, nettoyage
sans traces métier résiduelles, isolation, certification conservée, validation
historique du parent, filiation V15, publications et rapports protégés, rollback
après échec FK et conflits concurrents (publication, validation, archivage/admission).
Les services de création sont réels dans les tests SQL ; les vérifications
sémantiques externes y sont doublées et testées séparément dans les suites de preuves.

Commandes frontend, depuis `EduPilot-test-web` :

| Commande | Résultat |
|---|---|
| `npm run test:ui` | 146 réussis, 0 échec |
| `npm run test:workbench` | 108 réussis, 0 échec, 1 test préexistant ignoré (D2 : 71 + déterministe : 13 + catalogue : 24) |
| `npm run test:business-review` | 81 réussis, 0 échec |
| `npm run test:publication` | 47 réussis, 0 échec |
| `npm run test:d6` | 31 réussis, 0 échec |
| `npm run build` | Réussi, avertissements existants de sources TypeScript inutilisées |
| `git diff --check -- EduPilot-ai EduPilot-test-web` | Réussi |

Le contrôle global signale le défaut préexistant de ligne vide en fin de
`docker-compose.p37.e2e.yml` ; ce fichier n'est pas modifié ici. La vérification des
migrations par rapport à l'instantané de début d'intervention confirme leur identité.

## Limites et validation navigateur

La validation visuelle P3.7 et le parcours distribué réel restent à effectuer.
Les tests de concurrence utilisent des connexions PostgreSQL distinctes et les
permissions persistantes existantes ; ils ne constituent pas un déploiement
multi-réplicas. Aucun nouveau cycle de restauration/désarchivage n'est introduit.
Une publication récupérable interrompue avant finalisation doit être reprise avant
archivage : un nouvel appel de publication après archivage reste interdit.

Sur des données de validation explicitement autorisées :

1. Vérifier un nouveau DRAFT manuel et un DRAFT IA/D6 : corbeille rouge, nom exact,
   annulation sans DELETE ; suppression et nouvelle création sur fixtures jetables.
2. Vérifier que les configurations/certifications indépendantes restent consultables.
3. Vérifier la protection d'un DRAFT dont un frère a déjà été validé et le tooltip V15.
4. Archiver un scénario protégé après confirmation ; consulter Archivés et Tous,
   versions, audits, publications et rapports. Vérifier les liens directs depuis l'historique.
5. Confirmer l'absence d'admission de nouvelle version, validation, préparation,
   publication, exécution ou rejeu, et la poursuite des exécutions déjà admises.
6. Vérifier droits, jeton absent/invalide, conflit 409 et panne réseau ; aucune
   suppression ne doit être annoncée avant succès serveur.
7. Vérifier clavier, Escape, retour du focus, survol/toucher, affichage mobile et
   desktop et non-régression Projets/Catalogue.

Ne pas utiliser P38 ou les données historiques pour ces essais destructifs.

## Reconstruction et redéploiement PowerShell — à exécuter par l'opérateur

Depuis la racine du dépôt, conserver le nom Compose, le fichier d'environnement
et les overlays du déploiement P3.7 actuel. Cet exemple reprend l'activation V17
locale déjà validée. Aucune de ces commandes n'a été exécutée pendant l'intervention.

```powershell
$compose = @('-p','edupilot-p37','--env-file','integration/.env.integration',
  '-f','docker-compose.integration.yml','-f','docker-compose.p37.e2e.yml',
  '-f','docker-compose.p37.permissions.yml')
docker compose @compose config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration Compose invalide.' }
docker compose @compose build ai test-web
if ($LASTEXITCODE -ne 0) { throw 'Reconstruction échouée.' }
docker compose @compose up -d --no-deps ai test-web
if ($LASTEXITCODE -ne 0) { throw 'Redéploiement échoué.' }
docker compose @compose logs --tail 100 ai test-web
```

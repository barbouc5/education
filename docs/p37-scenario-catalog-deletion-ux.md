# P3.7 — Corbeilles cohérentes pour Scénarios et Catalogue Robot

## Analyse et périmètre

`/scenarios` utilise `ScenarioWorkflowCenterComponent` et
`ScenarioWorkflowCardComponent`. Les boutons précédents ouvraient directement
`DeleteActionComponent` ; la suppression des versions était proposée uniquement
pour le statut DRAFT. Le statut seul ne garantissait pas leur admissibilité.

`/robot-catalog` utilise `RobotCatalogComponent`. Il proposait déjà la suppression
physique d'un mot-clé, d'un argument persisté et d'une configuration locale,
ainsi que des opérations différentes de désactivation et de dissociation.

`DeletionController`/`DeletionService` fournissent les six types PROJECT,
SCENARIO, VERSION, KEYWORD, ARGUMENT et CATALOG. Le DTO existant contient
`name`, `token`, `allowed`, `blockers`. Les dépendances sont vérifiées en base
et revérifiées dans la transaction DELETE ; le jeton de confirmation détecte
une modification concurrente. Les contrôles métier n'ont pas été modifiés.

Le GET historique `/deletion-options` vérifie PROJECT_ACCESS mais ne contrôle
pas le jeton administratif. Pour préserver ce contrat tout en présentant une
admissibilité fidèle au DELETE, un GET additif protégé a été ajouté.

## Éléments couverts et protections réutilisées

| Élément | Position de la corbeille | Motifs de refus existants |
|---|---|---|
| Scénario | À droite du statut dans l'en-tête de carte | Dépendances protégées de chacune de ses versions |
| Version, DRAFT ou publiée | À droite de sa ligne | Publication, validation métier, préparation de source, opération durable V11, exécutions/rapports, provenance/consommation D6, filiation, configuration physiquement certifiée |
| Mot-clé | À droite de sa carte dans la liste | Scénarios/références du projet, prévisualisations D6, attestations physiques même expirées, profil validé/actif ; utilisation dans le setup/teardown |
| Argument persisté | Dans les paramètres du détail | Protections du catalogue et position non terminale |
| Configuration locale avec profil | À proximité de l'état du catalogue | Scénarios/références, prévisualisations D6, attestations, profil validé/actif |

Les motifs affichés proviennent directement du tableau `blockers` du serveur,
sans prétendre qu'un simple statut DRAFT signifie supprimable. Les contrôles
de catalogue restent **conservateurs au niveau du projet** : par exemple,
la présence d'un scénario suffit à protéger ses références de catalogue.
L'interface ne transforme pas ce motif en affirmation plus précise du type
« utilisé par ce scénario publié ».

Aucune suppression de ressource globale, de version de catalogue certifiée,
de binding immuable ou de connaissance Robot n'est ajoutée. La dissociation
d'une ressource et la désactivation d'un mot-clé/catalogue restent des actions
nommées distinctement. Le bouton « Retirer » de l'éditeur d'arguments continue
de modifier le formulaire local ; il ne constitue pas une suppression REST
immédiate. Un argument sans identifiant persisté n'a pas de corbeille REST.

## Interface et sécurité

- Même composant de corbeille pour les trois écrans, extrait de Projets.
- Rouge uniquement après `allowed: true` ; grisé pour tout refus ou échec.
- État neutre de chargement avec `aria-busy`.
- Nom accessible, `aria-disabled`, tooltip au survol/focus et au toucher ; Escape
  le referme. Les commandes grisées restent focusables pour lire le motif.
- Aucune confirmation et aucun DELETE depuis une corbeille grisée.
- Pour Scénarios/Catalogue, nouvelle vérification **avant** d'ouvrir le dialogue.
- Nom exact et empreinte serveur restent nécessaires ; double soumission bloquée.
- Le DELETE revérifie toujours les permissions et dépendances côté serveur.
- Un 409 affiche le motif, relit l'admissibilité et efface la saisie de
  confirmation. Aucun nouvel essai de suppression automatique.
- Un 401 signale le jeton absent/invalide ; 403 les droits ; 404 la cible
  introuvable ; 409 les dépendances/conflits ; réseau/5xx une vérification impossible.
- Succès seulement après réponse backend, toast commun et callbacks existants
  d'actualisation des listes. Les filtres et le projet restent conservés.

La file partagée limite à quatre les vérifications simultanées. Elle est
alimentée à l'initialisation ou lors du changement de cible/révision ; une
comparaison de clé évite les requêtes par cycle de rendu. Les requêtes quittées
ou obsolètes sont annulées ; les réponses tardives ne colorent pas une nouvelle
cible. Le rechargement des listes après mutation recrée les vérifications.
Projets conserve sa stratégie existante de chargement parent, également limitée
à quatre requêtes. Une nouvelle entrée dans une liste filtrée peut revérifier
la cible ; aucune admissibilité n'est mémorisée indéfiniment.

Les boutons de carte et les corbeilles sont des commandes sœurs, sans bouton
imbriqué. Les colonnes flexibles, les textes sécables et la largeur maximale
des tooltips conservent la disposition mobile. Les conteneurs des versions
laissent apparaître les tooltips sans les découper.

## API

Nouvelle route non destructive :

```text
GET /api/test-projects/{projectId}/deletion-eligibility
    ?type=SCENARIO|VERSION|KEYWORD|ARGUMENT|CATALOG
    &parentId=<si nécessaire>
    &itemId=<si nécessaire>
X-EduPilot-Admin-Token: <jeton existant>
```

Réponse : DTO existant `{name, token, allowed, blockers}` et
`Cache-Control: no-store`. Le filtre contrôle le jeton pour GET et HEAD,
y compris avec des paramètres de chemin ; le service contrôle PROJECT_ACCESS
et l'appartenance des éléments. Les droits V17 sont résolus comme auparavant.
Le refus `PROJECT_PERMISSION_DENIED` reçoit un message de permissions explicite.

Réutilisées sans modification des contrats DELETE :

```text
DELETE /api/test-projects/{projectId}/scenarios/{scenarioId}
DELETE /api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}
DELETE /api/test-projects/{projectId}/robot-catalog/keywords/{keywordId}/permanent
DELETE /api/test-projects/{projectId}/robot-catalog/keywords/{keywordId}/arguments/{argumentId}
DELETE /api/test-projects/{projectId}/robot-catalog/configuration
```

Le GET `/project-deletion-options` et le GET historique `/deletion-options`
restent disponibles. Aucun nouveau droit, cycle de vie ou effacement en cascade.
Aucune migration ; V16 et V17 sont conservées à l'identique.

## Fichiers de cette intervention

Frontend, sous `EduPilot-test-web/src/app/` :

- `shared/ui/delete-icon.component.ts` : composant commun (nouveau).
- `shared/ui/deletion-check-queue.service.ts` : file bornée/annulable (nouveau).
- `shared/ui/delete-action.component.ts` : confirmation pré-vérifiée et 409.
- `shared/ui/deletion.service.ts` : consultation protégée et diagnostics.
- `features/projects/project-delete-action.component.ts` : exports compatibles
  du composant commun, sans changer les entrées/sorties de Projets.
- `features/scenarios/scenario-workflow-card.component.ts` : cartes et versions.
- `features/robot-catalog/robot-catalog.component.ts` : catalogue et arguments.
- `shared/ui/ui.spec-runner.ts` : états, accessibilité, concurrence, conflits,
  confirmations, contrats et non-régression Projets.
- `features/scenario-workbench/scenario-workbench.spec-runner.ts` : fixtures
  explicites d'admissibilité pour les tests de navigation/workflow existants.
- `features/robot-catalog/robot-catalog.spec-runner.ts` : motifs, arguments,
  rechargement après suppression et conservation des filtres/projet.

Backend, sous `EduPilot-ai/src/` :

- `main/java/com/scholarmba/ai/cleanup/DeletionController.java`.
- `main/java/com/scholarmba/ai/cleanup/DeletionExceptionHandler.java`.
- `main/java/com/scholarmba/ai/project/security/AdminMutationFilter.java`.
- `test/java/com/scholarmba/ai/cleanup/DeletionControllerTest.java`.
- `test/java/com/scholarmba/ai/project/security/CreatorPermissionsPostgresIntegrationTest.java`.

Documentation : ce fichier. Les autres changements préexistants du répertoire
de travail ont été conservés.

## Tests et limites de validation

Exécutés dans une copie isolée des sources, avec Java 21/Maven 3.9.11 et les
dépendances Angular Linux. Les deux suites PostgreSQL utilisent des bases
nouvelles aléatoires sur un serveur natif scratch, jamais la base P3.7.

| Commande/vérification | Résultat |
|---|---|
| Backend ciblé : DeletionControllerTest, DeletionPostgresIntegrationTest, CreatorPermissionsPostgresIntegrationTest, CreatorProjectPermissionsTest, AdminMutationFilterTest, LocalDraftSecurityTest, ScenarioPublicationServiceTest, ScenarioPreparationServiceTest, CertificationVerifierTest, RobotCatalogCertificationServiceTest | 192 réussis, 0 échec, 0 ignoré |
| Dernier contrôle : DeletionControllerTest, AdminMutationFilterTest, CreatorProjectPermissionsTest, après durcissement des paramètres de chemin | 74 réussis, 0 échec, 0 ignoré |
| `npm run test:ui` | 140 réussis, 0 échec |
| `npm run test:workbench` | 107 réussis, 0 échec, 1 ignoré préexistant |
| `npm run build` | Réussi ; avertissements existants de sources TypeScript inutilisées |
| `git diff --check -- EduPilot-test-web` et contrôle ciblé backend | Réussi |

Le contrôle global du dépôt conserve une anomalie préexistante de ligne vide
finale dans `docker-compose.p37.e2e.yml:100`, fichier non modifié ici. Le contrôle
ciblé des fichiers de cette intervention passe.

Le contrôle backend principal inclut les protections SQL D6/V11/V4, le rollback,
les conflits concurrents, les droits persistés V17 et le refus pour une autre
identité. Il ne lance ni Runner ni publication physique. Le dernier contrôle administratif couvre aussi le refus des paramètres de chemin
qui pourraient contourner la vérification du jeton. Les totaux de ces deux
exécutions backend se recouvrent et ne doivent pas être additionnés.

Les tests JSDOM vérifient les commandes, le focus accessible, les tooltips et
les structures responsive ; ils ne mesurent pas les dimensions réelles d'un
navigateur. Le rendu desktop/mobile et le comportement natif du dialogue restent
à valider visuellement. Aucun déploiement Docker, test Robot Framework ou
changement de données P3.7 n'a été effectué.

Reproduction backend, uniquement avec le serveur PostgreSQL scratch prévu
par les tests (`127.0.0.1:55479`, rôle `deletion_test`) :

```powershell
Push-Location EduPilot-ai
mvn -B '-Dtest=DeletionControllerTest,DeletionPostgresIntegrationTest,CreatorPermissionsPostgresIntegrationTest,CreatorProjectPermissionsTest,AdminMutationFilterTest,LocalDraftSecurityTest,ScenarioPublicationServiceTest,ScenarioPreparationServiceTest,CertificationVerifierTest,RobotCatalogCertificationServiceTest' '-Dedupilot.deletion.scratch-port=55479' test
Pop-Location
Push-Location EduPilot-test-web
npm run test:ui
npm run test:workbench
npm run build
Pop-Location
git diff --check -- EduPilot-test-web
```

## Reconstruction et redéploiement PowerShell — non exécutés

Depuis la racine du projet. Conserver le nom Compose, les secrets et les
overlays du déploiement local existant ; l'exemple inclut l'activation V17
explicitement approuvée, sans modifier sa politique.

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

Ces commandes ne démarrent ni Runner ni tests Robot et ne réalisent aucun
rattachement administratif de Test2.

## Validation navigateur P3.7

1. Avec le jeton habituel, contrôler les corbeilles d'un scénario DRAFT, d'une
   version publiée et d'un DRAFT possédant des preuves ; comparer les tooltips
   aux réponses GET, sans effectuer de suppression réelle.
2. Vérifier les mots-clés protégés et les arguments persistés, ainsi que la
   configuration locale si un profil existe. Les actions Désactiver/Dissocier
   doivent rester distinctes.
3. Sans jeton, avec jeton invalide et sur un projet non autorisé, vérifier la
   corbeille grisée et l'absence de dialogue/DELETE.
4. Tester survol, Tab, activation clavier, Escape et toucher ; vérifier les
   titres longs, les tooltips et les dialogues sur mobile/desktop.
5. Vérifier le dialogue d'un élément admissible puis Annuler : aucune mutation.
   Les suppressions de succès ou conflits se testent sur fixtures isolées
   expressément autorisées, jamais sur des scénarios/keywords réels P3.7.
6. Vérifier Projets, ses options de suppression, la sélection du projet et les
   filtres des trois écrans. Aucun appel d'admissibilité par cycle de rendu.

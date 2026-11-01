# Architecture UI Angular — harmonisation EduPilot Test

Travail limité à `EduPilot-test-web`, sans ajout de dépendance. La page Scénarios fournit la référence : surfaces blanches, fond clair, boutons en pilule, hiérarchie compacte et preuves dans des sections dépliables. Les contrats HTTP et les règles D6/V11 restent inchangés.

## Routes et composition

| Route | Page | Présentation et sous-composants |
| --- | --- | --- |
| `/scenarios` | ScenarioWorkflowCenterComponent | Cartes scénario, workspace par version, cycle de vie, revue métier, préparation, publication et panneau d’exécution ; leur isolation existante est conservée. |
| `/projects` | ProjectsComponent | Liste des projets, formulaire administratif et environnements ; accès aux écritures de développement repliable. |
| `/robot-catalog` | RobotCatalogComponent | Projet, synthèse, keywords/arguments, ressources et profil ; certification/activation restent des actions explicites. |
| `/scenario-library/:scenarioId/versions/:versionId` | ScenarioVersionComponent | Détail historique d’une version, revue métier, publication et exécutions. |
| `/execution-history` | ExecutionHistoryComponent | Contexte projet, filtres scénario/version/environnement, pagination, comparaison et métadonnées. |
| `/execution-history/:executionId` | ExecutionDetailComponent | Statut réel, dates, actualisation, rejeu explicite et téléchargement vérifié des rapports ; identifiants et SHA dépliables. |
| `/execution-history/compare` | ExecutionComparisonComponent | Synthèse et tableaux de comparaison avec défilement horizontal accessible. |

La route de comparaison précède celle du détail. `/` et la route inconnue redirigent vers Scénarios. Les anciennes routes `/scenario-workbench/new` et `/scenario-library` conservent leurs redirections et le contexte. Workbench, formulaire déterministe, PreviewAnalysis/PreviewDraft sont intégrés au workflow. Les anciens ScenariosComponent et ScenarioLibraryComponent restent compilés ; aucune nouvelle route ne les expose. Campagnes et Modeler restent indisponibles, sans route fonctionnelle ajoutée.

## Fondations réutilisables

- `src/styles.scss` conserve les tokens couleur, surfaces, typographie, boutons et disclosures existants. Il importe `_ui-foundations.scss` et définit la coque et la navigation. Les styles locaux restent dans les décorateurs Angular : pas de déplacement massif ni de remplacement du système existant.
- `src/styles/_ui-foundations.scss` habille les contrôles natifs sous `.page`, avec une spécificité faible (`:where`) pour laisser les adaptations locales prioritaires. Boutons désactivés, champs, focus, cases à cocher, détails, cartes, filtres, tables et états partagent les mêmes règles. Les contrôles conservent leurs validateurs, événements et sémantique HTML.
- `primary-button`, `secondary-button` et `action-button` restent les classes de référence pour les actions. `glass-panel`, `ui-panel`, `ui-filters`, `ui-field`, `ui-table-scroll` structurent les surfaces. `workflow-disclosure` reste la section dépliable de référence.
- `PageHeaderComponent` produit un titre h1. `StatusBadgeComponent` affiche sans transformation le statut fourni, avec un ton visuel ; il ne déduit ni certification ni admissibilité. Un statut inconnu reste visible avec un ton neutre.
- `UiMessageComponent` présente les informations, avertissements, succès et erreurs. Une erreur utilise `role=alert`, les autres messages `role=status`.
- `UiStateComponent` distingue chargement et liste vide, avec `aria-busy`. Ces composants n’appellent aucune API et ne fabriquent aucun résultat.
- Le `FrenchDatePipe` existant est réutilisé dans les écrans qui employaient encore DatePipe par défaut. Les dates utilisent le fuseau du navigateur, avec décalage visible ; les valeurs serveur restent inchangées.

Navigation : fond opaque dans le flux du document, liens actifs avec `aria-current`, lien d’évitement vers l’unique main, retour à la ligne sur petit écran. Les tableaux défilables sont des régions nommées et accessibles au clavier. Les styles respectent `prefers-reduced-motion`. La validation visuelle et avec lecteur d’écran reste à effectuer dans un navigateur réel.

## Inventaire des composants et contrôles natifs

Comptage statique des balises dans les templates, après harmonisation ; les boucles Angular peuvent produire plusieurs contrôles à l’écran. Les nombres sont dans l’ordre **boutons / inputs / selects / textareas / tables / details**. Les contrôles restent natifs pour préserver l’accessibilité ; leur apparence est fournie par les styles partagés ou locaux, y compris les flèches d’arguments du catalogue.

| Composant | Contrôles présents |
| --- | --- |
| `AppComponent` | 0 / 0 / 0 / 0 / 0 / 0 |
| `ExecutionComparisonComponent` | 3 / 0 / 0 / 0 / 2 / 0 |
| `ExecutionHistoryComponent` | 6 / 6 / 3 / 0 / 1 / 0 |
| `ProjectsComponent` | 6 / 10 / 0 / 1 / 0 / 1 |
| `RobotCatalogComponent` | 22 / 8 / 3 / 2 / 0 / 0 |
| `BusinessReviewComponent` | 6 / 1 / 0 / 0 / 0 / 3 |
| `ScenarioLibraryComponent` | 6 / 1 / 1 / 1 / 0 / 0 |
| `ScenarioPublicationComponent` | 2 / 1 / 0 / 0 / 0 / 1 |
| `ScenarioVersionComponent` | 0 / 0 / 0 / 0 / 0 / 1 |
| `DeterministicScenarioFormComponent` | 6 / 3 / 2 / 1 / 0 / 1 |
| `PreviewAnalysisComponent` | 0 / 0 / 0 / 0 / 0 / 5 |
| `PreviewDraftComponent` | 2 / 1 / 0 / 1 / 0 / 0 |
| `ScenarioWorkbenchComponent` | 2 / 0 / 0 / 1 / 0 / 2 |
| `ScenarioWorkflowCardComponent` | 3 / 0 / 0 / 0 / 0 / 0 |
| `ScenarioWorkflowCenterComponent` | 5 / 0 / 1 / 0 / 0 / 0 |
| `ScenarioWorkflowVersionWorkspaceComponent` | 5 / 0 / 0 / 0 / 0 / 2 |
| `ScenariosComponent` | 6 / 0 / 0 / 1 / 0 / 0 |
| `VersionLifecycleComponent` | 3 / 0 / 0 / 0 / 0 / 0 |
| `ExecutionDetailComponent` | 5 / 0 / 0 / 0 / 0 / 2 |
| `VersionExecutionPanelComponent` | 2 / 1 / 1 / 0 / 0 / 0 |
| `PageHeaderComponent` | 0 / 0 / 0 / 0 / 0 / 0 |
| `StatusBadgeComponent` | 0 / 0 / 0 / 0 / 0 / 0 |
| `UiMessageComponent` | 0 / 0 / 0 / 0 / 0 / 0 |
| `UiStateComponent` | 0 / 0 / 0 / 0 / 0 / 0 |

## Correction du contexte de l’historique

Trois défauts confirmés dans le code :

1. `setProject` annonçait un changement de projet dès la première affectation. L’effacement avec notification est désormais réservé à une sélection antérieure réellement remplacée.
2. Une valeur DOM `[value]` ne synchronisait pas correctement le select quand ses options arrivaient plus tard. Le sélecteur utilise maintenant NgModel/SelectControlValueAccessor, également dans le catalogue.
3. Pendant `projects$.next`, le consommateur d’une URL pouvait sélectionner son projet ; le fallback de `ProjectContextService.load` l’écrasait ensuite. La génération est revérifiée après l’émission pour conserver cette sélection explicite.

Les filtres API projet/scénario/version existants sont conservés. Les générations de lecture empêchent les réponses tardives de repeupler l’ancien contexte. Les tests couvrent l’arrivée différée des projets, le projet affiché dans le select, une seule lecture initiale filtrée, l’absence de message trompeur, la réémission du même projet, le vrai changement de projet et une ancienne réponse tardive.

## Autres corrections limitées à la présentation et aux lectures

- Catalogue : le template `#loading` masquait le booléen `loading`, ce qui pouvait cacher l’erreur initiale derrière un chargement permanent. Il devient `#catalogPending`, avec erreur explicite et arrêt du chargement testés.
- Projets : les réponses tardives d’environnements sont écartées par génération et projectId ; les abonnements de lecture sont arrêtés à la destruction. Les formulaires et mutations gardent leurs contrats. « Configuration Robot présente » remplace « Robot prêt », qui ne démontrait pas l’admissibilité.
- Détail d’exécution : statut et publication restent distincts ; les diagnostics serveur restent visibles. Un défaut de lecture des rapports ne produit plus en parallèle un message de liste vide. Les contrôles de téléchargement, taille et SHA restent inchangés.
- Les sections techniques restent accessibles dans leurs composants existants. Les messages d’erreur de validation métier et publication sont habillés par UiMessage sans modification des conditions ni du texte serveur.

## Validation par lot

Commandes lancées dans des copies temporaires isolées de `EduPilot-test-web`, avec dépendances Linux déjà disponibles ; le node_modules Windows du dépôt n’a pas été remplacé. Les tests utilisent des doubles HTTP et ne sollicitent pas P3.7.

| Lot | Commandes | Résultats tests | Compilation |
| --- | --- | --- | --- |
| 1 — Fondations | `npm run test:ui` ; `npm run build` | 13 réussis, 0 échec, 0 ignoré | Réussie |
| 2 — Menu | `npm run test:ui` ; `npm run build` | 15 réussis, 0 échec, 0 ignoré | Réussie |
| 3 — Historique | `npm run test:ui` ; `npm run test:workbench` ; `npm run build` | UI : 17 réussis ; workbench/déterministe/catalogue : 97 réussis, 1 ignoré ; 0 échec | Réussie |
| 4 — Projets/catalogues | mêmes commandes que lot 3 | UI : 19 réussis ; workbench/déterministe/catalogue : 99 réussis, 1 ignoré ; 0 échec | Réussie |
| 5 — Harmonisation finale | `npm run test:unit` ; `npm run build` | 495 tests nommés réussis, 0 échec, 1 ignoré ; script de modèle supplémentaire réussi (4 assertions) | Réussie |

La suite finale comprend services 16, catalogue modèle 8, comparaison 9, contrats D1 132, D2 70 (+1 ignoré), déterministe 13, catalogue composant 16, D3 53, D4 81, D5 47, D6 31 et UI 19 : **495 tests nommés réussis**. Ne pas additionner les lots, qui réexécutent des tests communs. Le script modèle à quatre assertions n’émet pas de compteur de tests et est indiqué séparément.

Le test déjà ignoré avant ce travail est « Workflow Center garde l’IA par défaut et permet le mode déterministe sans mutation automatique » (sélecteur de projet vide / project-a attendu). Il n’a pas été désactivé par cette intervention et n’établit pas la réussite de ce cas. La compilation émet six avertissements de fichiers TypeScript inutilisés, sans erreur.

Contrôles finaux : `git diff --check -- EduPilot-test-web` réussit (code 0). Le contrôle global `git diff --check` reste en échec (code 2) sur une ligne vide finale préexistante dans `docker-compose.p37.e2e.yml:100`, hors périmètre et non modifiée ici. Les nouveaux fichiers du lot sont également contrôlés pour les espaces de fin de ligne.

## Fichiers de cette intervention

Liste comparée à l’état initial de ce travail : elle exclut les modifications backend et les changements Angular des travaux antérieurs déjà présents dans le workspace.

- `EduPilot-test-web/package.json`
- `EduPilot-test-web/src/app/app.component.ts`
- `EduPilot-test-web/src/app/core/services/project-context.service.ts`
- `EduPilot-test-web/src/app/features/execution-comparison/execution-comparison.component.ts`
- `EduPilot-test-web/src/app/features/execution-history/execution-history.component.ts`
- `EduPilot-test-web/src/app/features/projects/projects.component.ts`
- `EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.component.ts`
- `EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.spec-runner.ts`
- `EduPilot-test-web/src/app/features/scenario-library/business-review.component.ts`
- `EduPilot-test-web/src/app/features/scenario-library/scenario-library.component.ts`
- `EduPilot-test-web/src/app/features/scenario-library/scenario-publication.component.ts`
- `EduPilot-test-web/src/app/features/scenario-library/scenario-version.component.ts`
- `EduPilot-test-web/src/app/features/scenario-workbench/deterministic-scenario-form.component.ts`
- `EduPilot-test-web/src/app/features/scenario-workbench/scenario-workbench.component.ts`
- `EduPilot-test-web/src/app/features/scenarios/scenario-workflow-center.component.ts`
- `EduPilot-test-web/src/app/features/scenarios/scenarios.component.ts`
- `EduPilot-test-web/src/app/features/versioned-executions/execution-detail.component.ts`
- `EduPilot-test-web/src/app/shared/ui/page-header.component.ts`
- `EduPilot-test-web/src/app/shared/ui/status-badge.component.ts`
- `EduPilot-test-web/src/app/shared/ui/ui-message.component.ts`
- `EduPilot-test-web/src/app/shared/ui/ui-state.component.ts`
- `EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts`
- `EduPilot-test-web/src/styles.scss`
- `EduPilot-test-web/src/styles/_ui-foundations.scss`
- `EduPilot-test-web/tsconfig.ui-tests.json`
- `docs/angular-ui-architecture.md` (ce document).

## Validation manuelle restante

1. Parcourir les sept routes à largeur bureau, 768 px et 375 px : menu opaque sans recouvrement, formulaires et tableaux lisibles, aucun débordement global.
2. Naviguer au clavier : lien d’évitement, état actif, filtres, sections repliables et régions de tableaux. Vérifier les annonces avec lecteur d’écran.
3. Depuis V1 puis V2, ouvrir « Historique de cette version » : projet affiché après chargement, bons filtres, absence de notification initiale, aucun mélange ; changer de projet puis revenir par URL.
4. Consulter uniquement les exécutions existantes PASSED/UNKNOWN et leurs rapports ; vérifier visuellement les métadonnées et, si autorisé, le téléchargement. Ne pas utiliser lancement/rejeu/publication pour valider cette refonte.
5. Vérifier les détails de preuve, RobotPlan, revue métier et publication sur chaque version, sans effectuer de mutation ; contrôler aussi les listes vides et erreurs réelles disponibles.

Aucun déploiement Docker, aucune certification, aucune exécution Robot, aucune publication ni modification des données P3.7 n’a été effectué. Les tests unitaires et la compilation ne constituent pas une validation navigateur ou Docker.

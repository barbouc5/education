# MBA Pilote Tests — contexte Historique et logo MBA

Cette évolution remplace le comportement d’entrée directe et de réinitialisation décrit dans [le précédent bilan des filtres](p37-history-filters-ux.md). La cartouche repliable et sa présentation restent conservées.

## Contrats API examinés

- `RobotExecutionHistoryService.history` utilise `GET /api/test-projects/{projectId}/robot-executions`.
- `VersionedRobotExecutionController.history` exige le projet dans le chemin et appelle `access.requireAccess(projectId)` avant la lecture.
- `VersionedRobotExecutionService.history` transmet ce même projet aux requêtes de comptage et de pagination.
- L’ancien contrôleur `/api/robot-executions` ne fournit pas d’historique multi-projets.

**La consultation globale multi-projets n’est pas supportée par ces contrats.** Aucun appel sans projet, agrégation de résultats côté navigateur ni contournement d’autorisation n’est ajouté. La page présente à chaque ouverture une notification temporaire de type info : les résultats sont limités au projet de travail. Elle se ferme à la demande ou après huit secondes, avec un fondu de 180 ms ; les changements de filtres ne la réaffichent pas. Une future vraie vue globale demanderait une API dédiée autorisant chaque projet et paginant/triant l’ensemble côté serveur ; cela reste hors de cette intervention.

## Contexte de travail et filtres

| Entrée/action | Projet de travail | Critères et résumé | Lecture |
| --- | --- | --- | --- |
| Première entrée, aucun choix précédent | Premier projet actif de la liste accessible renvoyée par le serveur | « Contexte de travail : … · Aucun filtre supplémentaire » ; pas de filtre projet choisi explicitement | Historique limité à ce projet, faute d’API globale |
| Retour pendant la navigation Angular | Projet du service partagé, s’il reste dans la liste accessible | Restauration des critères appliqués seulement s’ils appartiennent à ce même projet | Une seule lecture filtrée |
| URL projet/scénario/version | Le projet explicite de l’URL est prioritaire | Critères URL ; noms/numéro issus des API ; « Projet : … » et badge de contexte | Uniquement la version demandée |
| Choix manuel d’un autre projet | Nouveau projet partagé | Ancien scénario, version, environnement et autres critères effacés ; portée projet explicite | Nouveau projet uniquement |
| Réinitialisation | Projet de travail conservé | Critères effacés, portée choisie explicitement retirée, résumé « Contexte de travail » | Ce projet sans critères supplémentaires ; pas de fausse vue globale |
| Ouverture/fermeture de la cartouche | Inchangé | Inchangés | Aucun appel supplémentaire |

La différence entre contexte automatique et projet choisi explicitement est un état de présentation. Dans tous les cas, l’API reste réellement limitée au projet affiché. Aucun état d’interface ne constitue une autorisation.

Un contexte URL inaccessible ne déclenche pas de repli silencieux sur un autre projet. Les contrôles backend restent décisifs. Les réponses tardives des anciens projets/versions et de leurs libellés restent écartées par les générations existantes. Aucun UUID complet n’est ajouté au résumé.

## Conservation pendant la navigation

- `ProjectContextService`, déjà fourni à la racine, conserve le projet partagé entre les pages. Sa méthode `load` préserve maintenant la sélection courante si elle reste active et présente dans la nouvelle liste, au lieu de l’effacer lorsqu’il existe plusieurs projets. La protection contre une sélection explicite pendant l’émission de la liste est conservée.
- Le nouveau `ExecutionHistoryStateService`, également fourni à la racine, conserve un instantané copié : identifiant du projet, critères appliqués et indication de portée projet explicite. Il ne conserve ni résultats, ni secrets, ni audits, ni décisions d’accès.
- La restauration ne s’effectue que pour le projet correspondant à la liste courante. Le contexte URL prend le dessus ; un changement effectif de projet invalide les critères dépendants.
- Les filtres en cours de saisie non appliqués ne sont pas mémorisés. La pagination et la sélection pour comparaison ne sont pas restaurées ; le retour relit les données serveur à la première page.

**Périmètre de conservation : navigation Angular dans l’instance ouverte.** Aucun `sessionStorage` n’est nécessaire pour ce besoin et aucun stockage navigateur supplémentaire n’est ajouté. Un rechargement complet ou un nouvel onglet démarre une nouvelle session de navigation ; seuls les paramètres URL explicites y sont conservés. La persistance après rechargement pourrait être ajoutée séparément si elle devient requise, avec revalidation des identifiants contre les projets accessibles.

## Logo

Le monogramme devient « MBA » blanc sur `var(--color-accent-indigo)`, le bleu existant. Le centrage, la taille de police, l’espacement et la largeur fixe permettent de conserver les trois lettres lisibles dans le menu responsive. Le monogramme reste décoratif (`aria-hidden`), avec le nom accessible « Accueil MBA Pilote Tests » porté par le lien. Le titre et « Plateforme BA » sont inchangés.

## Fichiers de cette intervention

- `EduPilot-test-web/src/app/app.component.ts` : lettres du monogramme.
- `EduPilot-test-web/src/styles.scss` : bleu et typographie du monogramme.
- `EduPilot-test-web/src/app/core/services/project-context.service.ts` : préservation du choix lors d’une nouvelle lecture de projets.
- `EduPilot-test-web/src/app/features/execution-history/execution-history-state.service.ts` : état de navigation partagé, nouveau fichier.
- `EduPilot-test-web/src/app/features/execution-history/execution-history.component.ts` : restauration, priorité URL, contexte automatique, réinitialisation et indication de portée API.
- `EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts` : tests adaptés et six tests supplémentaires.
- `docs/p37-history-filters-ux.md` : lien vers cette évolution pour signaler le comportement remplacé.
- `docs/p37-history-session-context.md` : ce document.

Les autres modifications présentes dans le workspace précèdent cette intervention.

## Tests exécutés

Exécution dans une copie temporaire du module avec dépendances Linux existantes ; aucun conteneur ni API P3.7 sollicité.

| Commande | Résultat final |
| --- | --- |
| `npm run test:ui` | 34 réussis, 0 échec, 0 ignoré |
| `npm run test:workbench` | 99 réussis, 0 échec, 1 ignoré préexistant |
| `npm run test:unit` | 510 tests nommés réussis, 0 échec, 1 ignoré préexistant ; script modèle supplémentaire avec 4 assertions réussies |
| `npm run build` | Réussite, code 0 ; cinq avertissements de fichiers TypeScript inutilisés |
| `git diff --check -- EduPilot-test-web` | Réussite, code 0 |

Le contrôle global `git diff --check` reste en échec (code 2) pour la ligne vide finale préexistante dans `docker-compose.p37.e2e.yml:100`, hors de ce périmètre et laissée intacte. Les nouveaux fichiers ont aussi été contrôlés pour les espaces de fin de ligne.

Ne pas additionner les suites ciblées à la suite complète. Le test ignoré préexistant concerne le mode IA/déterministe par défaut du Workflow Center (sélecteur de projet vide / project-a attendu).

Couverture : première sélection automatique, absence de requête globale, limite API affichée, conservation après destruction/recréation du composant pendant la navigation, restauration unique, URL V1/V2 prioritaire sur un autre projet mémorisé, séparation des critères par projet, liste rafraîchie sans écrasement d’un choix valide, réinitialisation, absence d’effet du repli, réponses tardives et logo accessible. Les contrats HTTP, permissions, parcours D6/V11 et rapports sont couverts par les suites existantes.

## Vérification manuelle P3.7

1. Depuis une session Angular neuve, ouvrir Historique : premier projet actif affiché comme contexte, cartouche fermée et message de portée limitée. Vérifier qu’aucune consultation globale n’est annoncée.
2. Choisir un autre projet, appliquer des critères, naviguer vers Scénarios/Catalogues puis revenir par le menu : retrouver le choix et les critères compatibles, sans données de l’ancien projet.
3. Depuis V1 puis V2, ouvrir l’historique de version malgré un autre projet mémorisé : vérifier la priorité URL, les libellés réels et les résultats de cette seule version.
4. Réinitialiser : conserver le projet de travail, retirer les critères et les paramètres URL, relire seulement son historique. Tester aussi les erreurs réelles de lecture disponibles.
5. Vérifier au clavier le repli, les filtres et le focus ; à 375 px puis sur bureau, contrôler le logo bleu, les trois lettres blanches, le titre, le sous-titre et le résumé sans débordement.
6. Vérifier séparément qu’un rechargement complet repart du contexte URL ou de l’initialisation, conformément au périmètre de conservation retenu.

Aucun déploiement Docker, aucune exécution Robot, aucune publication, aucune modification de données persistées ou des mécanismes D6/V11 n’a été effectué.

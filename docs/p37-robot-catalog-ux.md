# MBA Pilote Tests — bibliothèque des mots-clés Robot

## Analyse avant modification

La route `/robot-catalog` utilise `RobotCatalogComponent`, `ProjectContextService` et `ProjectRobotCatalogService`. Le composant initial affichait un sélecteur de projet, une synthèse à six champs et quatre sections : vue d’ensemble, mots-clés, ressources et profil. Il employait déjà des listes avec actions en ligne, pas de grand tableau HTML.

Fonctionnalités inventoriées et conservées :

- Lecture du catalogue, de sa configuration, du profil, des ressources, de la validation et des admissibilités logique et physique V4.
- Rapport de validation : erreurs, avertissements et contrôles non effectués ; diagnostics précis, conflits et états indisponibles.
- Création/édition d’un mot-clé, ressource associée, description, ordre, état et arguments.
- Arguments TEXT/ROUTE, longueur maximale, routes autorisées, ajout, retrait et réordonnancement.
- Activation/désactivation et suppression logique des mots-clés.
- Association, réordonnancement, activation/désactivation et dissociation des ressources approuvées.
- Édition du profil (version, Test Setup, Test Teardown), dates et version validée.
- Validation, activation et désactivation du catalogue ; actualisation de l’admissibilité.
- Préparation locale explicite sur le projet de démonstration, rapport des étapes, blocages et preuves disponibles.
- Gardes administratives, confirmations, version attendue, erreurs de concurrence et d’accès.

Les noms, descriptions et arguments sont les données métier. Les identifiants, chemins, ordre d’import, JSON, SHA-256 et diagnostics détaillés sont des données techniques. Les catégories, exemples d’utilisation, responsable de certification et attestation complète ne sont pas exposés par le DTO de consultation actuel.

## Les deux catalogues : limite démontrée du dépôt

Le contrat Angular et `ProjectRobotCatalogAdminController` exposent le catalogue de projet V4 sous `/api/test-projects/{projectId}/robot-catalog`. Le modèle `ProjectRobotCatalog` contient keywords, arguments, ressources et profil.

Aucun modèle/service/endpoint de catalogue de connaissances non certifiées n’a été trouvé dans le frontend ni dans les contrôleurs backend examinés. Les modes `CERTIFIED_ONLY`, `KNOWLEDGE_ONLY`, `HYBRID` n’existent pas dans ces contrats. Ils ne sont donc ni supprimés ni remplacés par de faux contrôles.

`BusinessKnowledgeRetrievalService` est explicitement une recherche locale dans le **catalogue certifié uniquement** : ses résultats `CERTIFIED_KEYWORD` et `CERTIFIED_ROUTE` proviennent des mêmes capacités certifiées. Les présenter comme un second catalogue non certifié serait incorrect.

Conséquence : l’onglet « Connaissances Robot » est présent, mais indique explicitement son indisponibilité dans cette version. Il ne contient ni liste inventée, ni compteur à zéro présenté comme mesuré, ni action de certification ou d’exécution fictive. La recherche y reste visible mais désactivée. L’ouverture de cette fonctionnalité et des trois modes exigerait des contrats supplémentaires, à valider séparément ; aucun backend n’est modifié ici.

## Nouvelle organisation

1. En-tête compact partagé : « CATALOGUES ROBOT », « Bibliothèque des mots-clés » et sous-titre demandé.
2. Projet de travail existant.
3. Synthèse compacte : nombre de mots-clés actifs certifiés uniquement si le catalogue courant est ACTIVE/configuré et que son diagnostic V4 correspond et retourne ELIGIBLE ; nombre d’erreurs/avertissements uniquement si le rapport correspond au projet et à la configuration. L’indicateur connaissances est omis, faute de données fiables. État du catalogue et admissibilité restent distincts.
4. Deux boutons d’onglet accessibles : « Capacités certifiées » et « Connaissances Robot ».
5. Recherche immédiate par nom ou description, insensible à la casse et aux accents, sur les définitions réellement chargées. Le GET catalogue renvoie la liste complète : aucun endpoint de recherche ni requête de recherche serveur n’est inventé. La catégorie n’est pas proposée comme filtre car elle n’existe pas dans les données.
6. Filtres avancés repliés avec résumé : état actif/inactif et ressource, combinés à la recherche locale. Ces filtres de présentation ne constituent pas des modes de certification.
7. Liste de capacités compactes avec nom, courte description, statut explicite et noms des arguments. Les définitions inactives restent consultables pour préserver leur administration. Une définition active n’est pas assimilée à une certification.
8. Panneau de consultation : présentation, arguments obligatoires/valeurs autorisées, configuration/profil et date physique disponible, puis détails techniques repliés (définition JSON, ressource, empreinte et diagnostic V4). Les métadonnées absentes sont signalées comme non fournies.
9. Section repliable « Administration et traçabilité V4 », gardant les quatre sections et tous les formulaires et actions précédents. « Nouveau mot-clé » ou « Modifier » ouvre cette section sur l’éditeur existant. Les métadonnées complètes du catalogue/projet restent consultables dans un disclosure secondaire.

Les détails et filtres dépendants sont nettoyés au changement de projet. Les lectures restent annulées par le `switchMap` existant ; aucune prévisualisation ni mutation n’est déclenchée par navigation, recherche, filtre ou consultation.

## API et logique conservées

Aucun service ni contrat REST n’est modifié. Lectures : catalogue, `/validation`, `/approved-resources`, `/eligibility`, `/design-eligibility`.

Mutations existantes, uniquement sur action explicite : CRUD/statut keywords, association/statut/dissociation ressources, profil, `/validate`, `/activate`, `/deactivate`, `/prepare-local`. Onze méthodes de mutation ont été comparées à l’état initial et sont identiques. `newKeyword` et `editKeyword` ajoutent seulement l’ouverture de l’éditeur ; `clear` nettoie aussi la sélection et les nouveaux filtres.

Les composants partagés existants sont réutilisés : PageHeader compact, UiState, UiMessage, StatusBadge, FrenchDatePipe, boutons, cartes, grilles et workflow-disclosure. Aucun changement n’est effectué sur Scénarios, Historique ou leurs composants partagés. Aucune dépendance UI ajoutée.

## Fichiers modifiés

- `EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.component.ts`
- `EduPilot-test-web/src/app/features/robot-catalog/robot-catalog.spec-runner.ts`
- `docs/p37-robot-catalog-ux.md`

## Tests

Commandes exécutées dans une copie isolée avec les dépendances Linux existantes :

| Commande | Résultat final |
| --- | --- |
| `npm run test:ui` | 38 réussis, 0 échec, 0 ignoré |
| `npm run test:workbench` | D2 : 70 réussis, 1 ignoré préexistant ; déterministe : 13 réussis ; catalogue : 22 réussis ; soit 105 réussis, 0 échec, 1 ignoré |
| `npm run build` | Réussite, code 0 ; avertissements préexistants de fichiers inutilisés |
| `git diff --check -- EduPilot-test-web` | Réussite, code 0 |

Les six nouveaux tests couvrent : navigation entre catalogues sans données fictives, recherche/accents/description et filtres, sélection et métadonnées repliées, ouverture de l’éditeur et garde administrative, absence de certification supposée/compteur obsolète, et nettoyage au changement de projet. Les seize tests catalogue existants continuent à vérifier expiration V4, diagnostics erronés ou indisponibles, conception indépendante, annulation des lectures et préparation locale bloquée sans répétition automatique.

Tous les appels HTTP des tests utilisent des doubles. Aucune API P3.7, certification réelle, publication ni exécution Robot n’est déclenchée. La suite complète `test:unit` n’a pas été relancée ; les suites UI et Workbench demandées ont été exécutées.

## Vérifications manuelles restantes

- Contrôler les cartes et le panneau de détail sur bureau, 768 px et 375 px, notamment les noms longs, formulaires et JSON dépliés.
- Naviguer au clavier entre onglets, recherche, filtres, capacités et disclosures ; vérifier le focus et les annonces des états.
- Vérifier sur les données P3.7 la cohérence du compteur certifié avec l’admissibilité V4 courante et la lisibilité des situations non admissibles.
- Vérifier l’accès aux formulaires/ressources/profil et aux diagnostics existants sans effectuer de mutation pendant la seule validation visuelle.
- L’onglet connaissances doit rester informatif tant qu’aucune API dédiée n’est validée et implémentée.

Aucun déploiement Docker, changement de base ou exécution Robot Framework n’a été effectué. Les tests de composants et la compilation ne remplacent pas la validation visuelle dans un navigateur réel.

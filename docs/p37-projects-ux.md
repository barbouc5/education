# P3.7 — Ergonomie de la page Projets

## Périmètre et analyse initiale

La route Angular `/projects` charge `ProjectsComponent`.
La page présentait une liste latérale et un formulaire permanent, avec les URL
des environnements immédiatement visibles. La consultation d'un projet restait
locale au composant ; elle ne sélectionnait pas le projet de travail partagé.

Données réellement exposées par `TestProjectService` :
- Liste des projets : nom, description, type d'application, état actif,
  présence de configuration Robot, révision administrative et version technique.
- Liste des environnements d'un projet : code, nom, état actif, URL navigateur
  et Runner.
- Création et modification des projets et des environnements.
- Aucune action de suppression exposée par ce service ou par
  `TestProjectController` ; aucune suppression ajoutée.

Les lectures utilisent `GET /api/test-projects` et
`GET /api/test-projects/{projectId}/environments`. Les écritures existantes
utilisent POST pour la création et PUT pour la modification. Aucun contrat REST,
service, modèle ou contrôleur n'est modifié par cette refonte.

## Organisation retenue

1. En-tête partagé compact « Mes projets de test » et action « Nouveau projet ».
2. Synthèse des projets retournés et réellement actifs ; nom du projet de travail
   observé sur le contexte partagé.
3. Recherche immédiate par nom/description, insensible à la casse et aux accents,
   regroupée avec le filtre actif/inactif dans « Filtres avancés », replié par
   défaut. Le résumé présente les critères réels. Replier le panneau ne réinitialise
   ni la recherche ni le statut ; seule la réinitialisation explicite les efface.
4. Grille de cartes : nom, description courte, état actif réel, présence de
   configuration Robot et repère du projet de travail.
5. Consultation locale des détails : informations générales, configuration,
   environnements et formulaires à la demande. Les identifiants, révisions et
   URL des environnements restent disponibles dans des sections techniques
   repliées par défaut.
6. Accès administratif de développement conservé dans sa section repliable.

Les cartes occupent la largeur disponible. Le panneau de consultation/édition
introduit une seconde colonne ; sous 850 px, les panneaux et formulaires passent
sur une colonne. Les actions autorisent leur retour à la ligne.

Les composants partagés réutilisés sont `PageHeaderComponent`,
`StatusBadgeComponent`, `UiMessageComponent` et `UiStateComponent`, ainsi que les
classes de panneaux, boutons, champs, badges et sections dépliables existantes.
Aucune dépendance ou modification des styles partagés n'est nécessaire.

## Contexte et protections

- « Consulter », « Modifier » et « Fermer les détails » ne sélectionnent pas le
  projet de travail.
- « Définir comme projet de travail » appelle exclusivement le mécanisme existant
  `ProjectContextService.selectProject`, pour un projet actif. Les consommateurs
  Scénarios, Historique et Catalogues continuent de recevoir le même observable.
- Le chargement de la liste n'introduit aucune sélection automatique supplémentaire.
- Les brouillons sont des copies ; les données de la liste ne sont pas modifiées
  pendant la saisie.
- Les requêtes de sauvegarde et leur normalisation restent celles du service
  existant, notamment `projectRevision` pour le verrouillage optimiste et l'en-tête
  administrateur réservé aux écritures.
- Les réponses tardives d'environnements sont ignorées après changement/fermeture
  des détails. Une sauvegarde tardive ne réouvre pas le projet quitté.
- La présence de configuration Robot n'est pas présentée comme une certification.
  Aucune action D6, V4, V11 ou d'exécution n'est introduite.
- Les erreurs serveur restent visibles ; le brouillon est conservé en cas de refus.
  Les états de chargement, liste vide et recherche sans résultat sont distincts.

## Génération de l'identifiant technique

Validation vérifiée côté frontend et backend :
- `ProjectRequest.technicalKey` applique `[a-z][a-z0-9-]{1,49}` après trim.
  La première position doit être une lettre minuscule ; longueur 2 à 50.
- `TestProjectService.updateProject` refuse tout changement de clé existante.
- La création traduit un doublon en HTTP 409, code
  `PROJECT_TECHNICAL_KEY_CONFLICT`.

À la création, chaque modification du nom génère la clé tant qu'elle n'a pas été
personnalisée. La normalisation utilise NFKD, supprime les marques Unicode,
convertit en minuscules, remplace les groupes de séparateurs/caractères non
autorisés par un tiret, retire les tirets périphériques, limite à 50 caractères,
puis retire un éventuel tiret final issu de la troncature.

Une génération impossible (nom vide, seulement des symboles, une seule lettre,
début numérique, etc.) ne reçoit aucun préfixe ou suffixe artificiel.
Une clé invalide n'est jamais envoyée : le formulaire explique le format et ouvre
les options avancées au refus de sauvegarde. L'utilisateur peut choisir une clé
valide manuellement. La validation locale accepte le même trim que le service
REST/backend.

La clé est dans « Options avancées », replié par défaut. Toute saisie manuelle
désactive le suivi automatique du nom. « Régénérer à partir du nom » réactive ce
suivi. Un doublon renvoyé par le backend affiche une erreur explicite et ouvre les
options pour correction ; aucune vérification d'unicité locale ou numérotation
automatique n'est ajoutée. En modification, la clé est désactivée et le renommage
du projet la conserve intégralement.

Seize tests UI supplémentaires vérifient les cinq exemples métier, les
séparateurs, les accents Unicode décomposés, la normalisation Unicode de
compatibilité, les limites de longueur, les clés impossibles/invalides,
l'interaction réelle du nom et du champ technique, les personnalisations, le
retour au mode automatique, l'immuabilité, les doublons et le repli des filtres.

## Vérifications sandbox

Les dépendances node_modules du poste étant destinées à Windows, les commandes
sont exécutées dans une copie isolée des sources avec les dépendances Linux
existantes, sans modification des dépendances du dépôt.

| Commande depuis le module isolé | Réussis | Échoués | Ignorés |
| --- | ---: | ---: | ---: |
| `npm run test:ui` | 62 | 0 | 0 |
| `npm run test:workbench` | 105 | 0 | 1 |
| Total | 167 | 0 | 1 |

Le test Workbench déjà ignoré concerne « Workflow Center garde l'IA par défaut
et permet le mode déterministe sans mutation automatique » (sélecteur de projet
vide) ; son traitement n'a pas été modifié.

Les tests UI couvrent les indicateurs, l'absence de sélection
implicite, la recherche et les filtres, les détails techniques repliés, la
sélection explicite et sa propagation, les formulaires création/modification et
la révision optimiste, les conflits serveur, les environnements et leurs réponses
tardives, ainsi que les états vides/chargement et le focus clavier. Les tests UI
existants conservent les vérifications Historique V1/V2 et menu ; les tests
Workbench incluent la conception déterministe et les Catalogues Robot.

`npm run build` : compilation Angular réussie. Cinq avertissements existants
signalent des fichiers TypeScript inclus dans la compilation mais inutilisés.

`git diff --check -- EduPilot-test-web` : code de sortie 0.

## Limites et recette manuelle

- La recherche et les compteurs portent sur la liste retournée par l'API. Aucun
  filtre serveur, compteur supplémentaire, responsable ou date n'est inventé.
- `robotConfigured` décrit une présence de configuration, pas l'éligibilité.
- Les tests JSDOM vérifient les interactions et sémantiques DOM, pas le rendu
  réel, les dimensions CSS ou un audit complet d'accessibilité.
- Vérifier desktop/mobile : grille, ouverture/fermeture des détails, noms longs,
  formulaires, retour à la ligne des actions, états actif/inactif.
- Vérifier au clavier les boutons, sections repliables et champs.
- Créer un brouillon : le nom alimente la clé sans ouvrir les options ; une
  personnalisation résiste au renommage ; la régénération réactive le suivi.
  Vérifier la lisibilité des erreurs et les options ouvertes sur un doublon.
- Replier/rouvrir les filtres et vérifier la persistance de la recherche, du
  statut et de leur résumé.
- Dans un environnement de recette autorisé, vérifier création/modification,
  conflit de révision et erreurs administratives, puis la propagation d'une
  sélection explicite vers Scénarios, Historique et Catalogues. Consulter une
  autre carte doit laisser ce contexte inchangé.
- Aucun déploiement Docker, aucune base P3.7 modifiée, aucun lancement Robot ni
  publication pendant cette intervention.

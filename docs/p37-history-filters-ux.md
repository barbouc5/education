# MBA Pilote Tests — filtres de l’historique

> Évolution suivante : [contexte de session et logo MBA](p37-history-session-context.md). Les règles de première visite et de réinitialisation décrites ci-dessous correspondent à l’étape précédente.

## Référence visuelle

La maquette demandée a été ouverte avant toute modification Angular. Son nom réel dans le dépôt est `docs/Capture d'écran 2026-10-30 070822.png`, au lieu de `docs/2026-10-30 070822.png`.

L’implémentation reprend la cartouche bordée, l’icône de filtres, le titre, le badge bleu « Contexte transmis », le chevron et le résumé horizontal discret. Les résultats sont placés hors de la cartouche, sous leur propre titre. Les couleurs, boutons, focus et disclosures utilisent les fondations UI existantes.

Adaptations :

- Les onglets de démonstration « Depuis Scénarios / Accès direct » et le badge « Maquette » ne sont pas ajoutés au produit : le comportement dépend du véritable contexte URL.
- Le disclosure utilise le composant HTML natif `details/summary`, habillé par `workflow-disclosure`, pour conserver son fonctionnement clavier.
- Le résumé revient à la ligne sur petit écran ; le formulaire utilise la grille responsive partagée.
- La capture montre la cartouche fermée. Dans sa partie ouverte, les champs d’identifiants scénario/version/environnement existants sont conservés. Les libellés lisibles du résumé sont obtenus par les API existantes ; aucun UUID n’est affiché dans ce résumé.

## Comportement

- Accès direct sans paramètres : cartouche fermée, aucun projet/scénario/version présélectionné, même si le contexte global contient déjà un projet. Résumé « Aucun filtre sélectionné » ; aucune lecture d’historique tant qu’un projet n’est pas choisi. L’ordre technique par défaut reste la mise en file récente.
- Accès depuis Scénarios : les trois paramètres projet/scénario/version restent appliqués à la première requête, sans notification de changement de projet à l’initialisation. La cartouche reste fermée.
- La sélection explicite d’un projet conserve le comportement existant : elle charge son historique, limité à ce projet, puis permet de préciser les critères.
- Les champs éditables et les critères appliqués sont séparés. La saisie seule ne change ni le résumé ni les critères utilisés pour la pagination. « Appliquer les filtres » efface l’ancienne sélection de comparaison, charge les critères, ferme la cartouche et rend le focus au summary. Les dates invalides sont signalées avant l’appel API.
- « Réinitialiser » efface les critères et le projet locaux, les résultats, les comparaisons et les trois paramètres URL. Le contexte projet global reste intact. Aucun accès global non filtré n’est tenté après effacement du projet.
- Un véritable changement de projet remet à zéro les critères dépendants. La modification du champ scénario efface le champ version ; les changements URL V1/V2 restent pris en compte.
- L’URL conserve les identifiants projet/scénario/version appliqués pour les liens de consultation et de comparaison. Les autres critères restent locaux à la consultation, comme précédemment.

## Libellés et isolation

Services réutilisés, uniquement en lecture :

- `PersistedRobotScenarioService.get(projectId, scenarioId)` pour le nom métier.
- `PersistedRobotScenarioService.version(projectId, scenarioId, versionId)` pour le numéro de version.
- `TestProjectService.listEnvironments(projectId)` lorsqu’un filtre environnement est appliqué.

Les identifiants projet/scénario/version des réponses sont vérifiés avant d’afficher leurs libellés. Pendant la lecture, le résumé affiche « Chargement… ». En cas d’erreur ou de réponse incohérente, il affiche « Libellé indisponible », sans nom de secours inventé. Une erreur de résultats reste affichée séparément.

Des générations distinctes protègent les résultats, métadonnées des rapports et libellés contre les réponses tardives d’une ancienne sélection. Réinitialisation et destruction invalident également ces lectures. Ouvrir/replier la cartouche ne déclenche aucun appel HTTP. Les statuts serveur, notamment UNKNOWN, restent inchangés.

## Fichiers modifiés pour cette intervention

- `EduPilot-test-web/src/app/features/execution-history/execution-history.component.ts` : template, styles locaux, séparation saisie/application, contexte local et résolution des libellés.
- `EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts` : neuf tests de filtres et adaptation du test d’initialisation à froid aux lectures de libellés.
- `EduPilot-test-web/src/app/features/scenario-workbench/scenario-workbench.spec-runner.ts` : doubles des services de libellés pour les tests existants d’historique.
- `docs/p37-history-filters-ux.md` : ce bilan.

Les autres changements déjà présents dans le workspace appartiennent aux travaux antérieurs.

## Vérifications exécutées

Commandes lancées dans une copie temporaire isolée avec dépendances Linux, sans remplacement du node_modules Windows :

| Commande | Résultat final |
| --- | --- |
| `npm run test:ui` | 28 réussis, 0 échec, 0 ignoré |
| `npm run test:workbench` | 99 réussis, 0 échec, 1 ignoré préexistant |
| `npm run test:unit` | 504 tests nommés réussis, 0 échec, 1 ignoré préexistant ; script modèle supplémentaire réussi, avec ses 4 assertions |
| `npm run build` | Réussite, code 0 ; cinq avertissements de fichiers TypeScript inutilisés |
| `git diff --check -- EduPilot-test-web` | Réussite, code 0 |

Ne pas additionner ces suites : la suite complète réexécute les tests ciblés. Le test déjà ignoré est « Workflow Center garde l’IA par défaut et permet le mode déterministe sans mutation automatique » (sélecteur de projet vide / project-a attendu).

Les neuf nouveaux tests couvrent : entrée directe malgré un projet global, entrées V1 et V2, libellés réels sans UUID, indépendance du tableau, ouverture native et fermeture à l’application, retour de focus, critères appliqués et pagination, réinitialisation et nettoyage URL, réponses tardives V1/V2 et scénario/projet, erreur de libellés et dates invalides. Les tests existants vérifient aussi le sélecteur après arrivée différée des projets et l’absence de notification à l’initialisation.

## À vérifier manuellement

1. Comparer la cartouche fermée à la capture, sur bureau puis à 768 px et 375 px ; contrôler le retour à la ligne du résumé et l’absence de débordement global.
2. Depuis le menu Historique, vérifier le résumé vide et l’absence de présélection. Ouvrir avec Entrée/Espace, parcourir les champs avec Tab et contrôler les indicateurs de focus.
3. Depuis les versions V1 et V2 existantes, vérifier les noms et numéros issus du serveur, le projet affiché dans la liste une fois la cartouche ouverte et les résultats propres à la version.
4. Appliquer un statut, des dates et un environnement, puis paginer ; contrôler la fermeture, le résumé et le maintien du focus. Réinitialiser puis choisir un autre projet.
5. Contrôler les annonces du disclosure et des erreurs avec lecteur d’écran. Les tests JSDOM de structure/focus ne constituent pas une validation clavier ou responsive dans un navigateur réel.

Aucun déploiement Docker, aucune publication, aucune exécution Robot, aucune modification de données persistées ou de contrat backend n’a été effectué.

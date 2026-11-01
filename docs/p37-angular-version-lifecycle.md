# P3.7 — Cycle de vie Angular par version

## Changement

Le cycle de vie global du scénario utilisait la dernière version et la dernière
exécution du scénario, potentiellement rattachée à une autre version. Il est
remplacé par une cartouche dans les détails de chaque version.

La cartouche présente quatre étapes : provenance D6, audits de validation métier,
préparation de source et publication durable V11. Les exécutions restent dans
leur section séparée : dernière exécution de cette version, statut serveur et
liens vers le détail/historique et les rapports existants.

Les détails se chargent à la première ouverture d'une version. Le repli conserve
son instance. Pour une version déterministe, les audits et l'opération V11 sont
lus par la session de publication existante et partagés avec la cartouche et le
panneau de publication. Il n'y a pas de lecture globale supplémentaire des
preuves du scénario. Le bouton de relecture cible uniquement la version ouverte.

Les preuves sont contrôlées par projet, scénario et version avec les contrats
existants. La préparation est rapprochée du SHA-256 source et la publication des
réponses version/audits/V11. Un statut PUBLISHED seul ne prouve pas V11. Un audit
de validation atteste son contenu enregistré ; il ne confère pas une approbation
au contenu courant ni une éligibilité actuelle du catalogue.

Les versions historiques sans provenance D6 restent consultables. Une erreur
d'audits ou de V11 n'est pas transformée en validation ou en absence de preuve.
Les erreurs HTTP 401/403, 404 et 500 restent distinguées. Les changements de
contexte annulent les anciennes lectures et effacent la session précédente.

Les actions métier, préparation, publication et lancement restent dans leurs
composants et gardent leurs confirmations et contrôles existants. Les boutons
de la cartouche ouvrent les sections correspondantes, sans mutation.
Après une action métier/préparation, le bouton de relecture permet de relire les
preuves persistées ; la cartouche ne simule pas une transition de statut.

## Fichiers concernés par cette intervention

Dans `EduPilot-test-web/src/app/features/` :

- `scenarios/version-lifecycle.component.ts` : nouvelle cartouche de présentation.
- `scenarios/scenario-workflow-version-workspace.component.ts` : partage des
  preuves, lecture historique V11, contrôles de contexte et annulation.
- `scenarios/scenario-workflow-card.component.ts` : suppression de la cartouche
  globale et du résumé mélangeant version courante et dernière exécution.
- `scenarios/scenario-workflow-center.component.ts` : suppression de la lecture
  et de l'agrégation globales des preuves.
- `versioned-executions/version-execution-panel.component.ts` : libellés par
  version, dernière exécution et absence distinguée d'une erreur de lecture.
- `scenario-workbench/scenario-workbench.spec-runner.ts` : tests du cycle par
  version, chargement différé, partage de session, relecture ciblée, isolation,
  erreurs HTTP et annulation.

Les modifications antérieures du workspace sont conservées. Aucun contrat ni
code backend, aucune migration et aucune donnée P3.7 ne sont modifiés.

## Tests sandbox — 30 octobre 2026

Exécution depuis une copie de travail isolée
`/tmp/edupilot-version-lifecycle-ibucakqb`, avec les dépendances Linux existantes
de `/tmp/edupilot-web-check/node_modules`. Les six sources applicatives/test de
cette intervention ont été comparées à la copie testée : identiques, hors
normalisation de fin de fichier. Aucun changement de dépendance n'est nécessaire.

Commandes exécutées depuis ce module :

```bash
npm run test:workbench
npm run test:unit
npm run build
```

Le premier passage ciblé a révélé une erreur de détection de changements Angular
avec une session enfant immédiatement disponible. Le rattachement différé de la
session, protégé par la génération du contexte, corrige cette erreur. Le passage
ciblé suivant puis la suite complète ont réussi.

| Suite finale (`npm run test:unit`) | Réussis | Échecs | Ignorés |
|---|---:|---:|---:|
| Services Robot | 16 | 0 | 0 |
| Modèle catalogue | 8 | 0 | 0 |
| Comparaison d'exécutions | 9 | 0 | 0 |
| Contrats HTTP D1 | 132 | 0 | 0 |
| Workbench / cycle par version D2 | 67 | 0 | 1 |
| Conception déterministe P3.6 | 13 | 0 | 0 |
| Composant catalogue V4 | 14 | 0 | 0 |
| Brouillons D3 | 53 | 0 | 0 |
| Validation et préparation D4 | 81 | 0 | 0 |
| Publication D5 | 47 | 0 | 0 |
| Suivi et rapports D6 | 28 | 0 | 0 |
| **Total des tests nommés** | **468** | **0** | **1** |

Le script additionnel du modèle de scénario persistant passe également
(quatre assertions). Le test ignoré est déjà désactivé dans le dépôt :
« Workflow Center garde l’IA par défaut et permet le mode déterministe sans
mutation automatique », motif : sélecteur de projet vide au lieu de project-a.

Compilation Angular réussie, code de sortie 0. Elle signale six fichiers
TypeScript inclus mais inutilisés, sans erreur de compilation.
`git diff --check -- EduPilot-test-web docs/p37-angular-version-lifecycle.md`
réussi. Journaux : `/tmp/edupilot-version-lifecycle-unit.log` et
`/tmp/edupilot-version-lifecycle-build.log`.

Ces tests utilisent des réponses HTTP simulées uniquement dans les fixtures ;
le code de l'interface n'ajoute aucun état de publication ou d'exécution simulé.
Ils ne constituent pas une validation navigateur contre P3.7.

## Vérification manuelle après déploiement autorisé

1. Ouvrir le scénario `573d0e0a-248c-4f66-bf9f-edbf86292302` dans Scénarios.
2. Ouvrir les détails V2 (`a3c307ec-c6fd-4374-a370-740d6e698340`) : vérifier ses
   quatre étapes depuis les réponses serveur et son exécution PASSED dans la
   section séparée. Vérifier les liens de détail et d'accès aux rapports.
3. Ouvrir V1 et comparer ses réponses serveur propres : catalogue V4, publication
   et preuves propres. Aucun audit ou résultat V2 ne doit apparaître dans V1.
4. Replier et rouvrir les détails : absence de relecture des preuves. Utiliser
   ensuite « Relire les preuves de cette version » et vérifier le versionId
   de chaque requête ; l'autre version ne doit pas être rechargée.
5. Recharger la page depuis son lien versionné et vérifier la version choisie.
   Vérifier les sections de validation/préparation/publication sans confirmer
   de mutation ni lancer Robot.

Aucun déploiement Docker ni appel réel de publication, certification ou exécution
Robot n'a été effectué pour cette intervention.

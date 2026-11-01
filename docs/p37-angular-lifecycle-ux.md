# P3.7 — Ergonomie du cycle de vie par version

## Présentation livrée

Le cycle de publication comporte quatre étapes compactes : Conception D6 →
Validation métier → Préparation Robot → Publication V11. Leurs états restent
calculés à partir des mêmes preuves persistées et des mêmes contrôles de
cohérence qu'avant cette intervention.

Les libellés distinguent Confirmé, En attente, En cours, Inconnu, Indisponible
et Historique. Une lecture en cours est indiquée explicitement. Les couleurs,
espacements, boutons secondaires et badges réutilisent les styles EduPilot.
La grille passe de quatre à deux colonnes, puis à une sur écran étroit.

Chaque étape est un bouton accessible au clavier avec un libellé comprenant
le numéro de version, son état et une description de preuve. Sa sélection ouvre
la section existante, fait défiler son contenu et place le focus sur le titre
de la preuve concernée, dans la même version. Les clés de suivi des étapes
conservent les boutons et le focus lors des détections de changements Angular.

Métadonnées, RobotPlan et preuves détaillées commencent repliés. Le panneau
d'exécution des versions publiées reste disponible séparément. Les audits et
V11 sont toujours chargés une fois à la première ouverture de version via la
session partagée ; sélectionner une étape ne les recharge pas. Aucune preuve
n'est copiée d'une version vers l'autre.

Les exécutions ont leur propre bloc avec le statut serveur de la dernière
exécution de cette version, un lien « Détail et rapports » et un lien
« Historique de cette version ». UNKNOWN reste UNKNOWN ; une publication
confirmée n'est pas utilisée comme résultat d'exécution.

Les dates sont présentées par un pipe français commun, avec secondes et fuseau
horaire du navigateur. Les timestamps persistés ne sont pas modifiés.

## Écarts corrigés pendant la revue

- Le détail d'exécution préfixait tout `errorMessage` par « Erreur », même avec
  PASSED. Le contenu est conservé sous « Diagnostic serveur » pour PASSED et
  « Message serveur » pour les autres statuts. Les erreurs HTTP réelles restent
  présentées séparément.
- La page d'historique conservait scenarioId/versionId de l'URL uniquement pour
  les liens de retour. Elle les applique maintenant aux filtres de lecture API,
  dès la première requête et lors d'un changement de version dans le même projet.
  Les anciennes lignes et métadonnées sont effacées au changement de version et
  les réponses tardives restent rejetées par la garde de génération existante.
- Les identifiants des titres de publication et d'exécution, ainsi que ceux des
  sélecteurs d'environnement, sont distincts par version pour les relations ARIA.

## Fichiers de cette intervention

Sous `EduPilot-test-web/src/app/` :

| Fichier | Changement |
|---|---|
| `features/scenarios/version-lifecycle.component.ts` | Parcours compact, badges, sélection et accessibilité |
| `features/scenarios/scenario-workflow-version-workspace.component.ts` | Navigation vers les preuves, focus local et détails repliables |
| `features/scenarios/scenario-workflow-card.component.ts` | Présentation des versions et dates |
| `features/scenario-library/scenario-publication.component.ts` | Titres ciblables, ARIA et dates |
| `features/scenario-library/business-review.component.ts` | Dates françaises |
| `features/versioned-executions/version-execution-panel.component.ts` | Bloc d'exécution, badges, liens d'historique/rapports, ARIA et dates |
| `features/versioned-executions/execution-detail.component.ts` | Diagnostic PASSED, boutons et dates |
| `features/execution-history/execution-history.component.ts` | Filtres issus du lien versionné et dates |
| `shared/ui/french-date.pipe.ts` | Nouveau format de date partagé |
| `features/scenario-workbench/scenario-workbench.spec-runner.ts` | Tests ergonomiques, navigation, focus, historique et dates |
| `features/versioned-executions/versioned-execution.spec-runner.ts` | Tests PASSED/UNKNOWN et rapports |

Cette documentation est ajoutée à ces fichiers. Les changements préexistants du
workspace sont conservés. Aucun contrat API ni règle métier D6/V11 n'est changé.

## Résultats sandbox — 30 octobre 2026

Commandes exécutées depuis une copie isolée du module Angular :

```bash
npm run test:workbench
npm run test:d6
npm run test:unit
npm run build
```

La suite complète et la compilation finales utilisent les sources dans
`/tmp/edupilot-lifecycle-ux-a5xgwev8`, avec les dépendances Linux existantes de
`/tmp/edupilot-web-check/node_modules`. Les onze fichiers Angular de cette
intervention sont identiques aux sources testées, vérification octet par octet.
Aucun fichier de dépendance n'a été modifié.

| Suite finale | Réussis | Échecs | Ignorés |
|---|---:|---:|---:|
| Services Robot, modèle catalogue, comparaison | 33 | 0 | 0 |
| Contrats HTTP D1 | 132 | 0 | 0 |
| Scénarios / parcours compact / navigation / historique D2 | 70 | 0 | 1 |
| Conception déterministe et composant catalogue | 27 | 0 | 0 |
| Brouillons D3 | 53 | 0 | 0 |
| Validation et préparation D4 | 81 | 0 | 0 |
| Publication D5 | 47 | 0 | 0 |
| Suivi et rapports D6 | 31 | 0 | 0 |
| **Total des tests nommés** | **474** | **0** | **1** |

Le script additionnel du modèle de scénario persistant passe également
(quatre assertions). Le test ignoré était déjà désactivé avant l'intervention :
sélecteur de projet vide au lieu de project-a dans le test Workflow Center du
mode IA par défaut.

Les tests couvrent notamment les quatre boutons et leurs libellés accessibles,
le focus dans la preuve choisie de V2, l'absence de focus/lecture dans V1,
l'absence de nouvelle lecture à chaque sélection d'étape, les états distincts,
le filtre d'historique dès la première requête, le retrait des anciennes lignes
au changement de version, le rejet des réponses tardives et les liens de rapports.
PASSED conserve son diagnostic sans préfixe « Erreur » ; UNKNOWN est inchangé.

`npm run test:unit` et `npm run build` : codes de sortie 0. La compilation
signale les six fichiers TypeScript inclus mais inutilisés déjà observés avant
cette intervention, sans erreur. Journaux finaux :
`/tmp/edupilot-lifecycle-ux-unit-final.log` et
`/tmp/edupilot-lifecycle-ux-build-final.log`.

`git diff --check -- EduPilot-test-web docs/p37-angular-lifecycle-ux.md` : réussi.
Ces tests DOM et HTTP simulés ne remplacent pas la validation visuelle dans le
navigateur contre P3.7. Aucun état de fixture n'est intégré à l'interface réelle.

## Validation manuelle restante

Après un déploiement autorisé séparément :

1. Ouvrir V1 puis V2 du scénario P3.7 et vérifier leurs catalogues, statuts et
   preuves propres. Replier et rouvrir sans nouvelle lecture des preuves.
2. Parcourir les quatre étapes au clavier, vérifier le focus et le défilement
   vers la preuve correcte, sans déplacement vers l'autre version.
3. Vérifier la présentation à quatre/deux/une colonnes sur ordinateur et écran
   étroit, ainsi que le contraste, les dates françaises et le fuseau affiché.
4. Depuis V2, ouvrir les détails/rapports de la dernière exécution, puis son
   historique. Confirmer les filtres scenarioId et versionId de la requête GET.
5. Vérifier la présentation d'un résultat PASSED et de l'UNKNOWN historique ;
   ne confirmer aucun lancement, rejeu ou publication pour cette vérification.

Aucun Docker, changement de données P3.7, lancement Robot, publication ou
certification n'est effectué dans cette intervention.

# Assistant de finalisation des scénarios IA

## Choix et frontières

L’analyse existante produit une compréhension métier, puis un mapping fermé et un
assemblage déterministe. Une analyse partielle ne possède pas de preview consommable.
L’ancien éditeur structuré modifiait uniquement le nom et les arguments d’un plan complet.
La persistance des scénarios utilise JDBC et le compteur transactionnel de versions existant.

L’assistant étend `StructuredVersionEditorComponent`. Il utilise les mêmes scénarios,
versions, permissions projet, catalogue, générateur Robot et parcours métier/V11.
Il ne crée pas de catégorie de scénarios supplémentaire.

La migration **V22** ajoute un document de travail JSON par version, ses révisions
attribuées à l’acteur serveur et des propositions IA. Les étapes portent un identifiant
stable, une description, un identifiant de mot-clé du projet, des arguments ordonnés,
une origine et un état (`UNRESOLVED`, `VALIDATED`, `REVALIDATION_REQUIRED`).
Ces états d’édition ne remplacent pas l’audit de validation métier.

Un document incomplet reste sauvegardable. Son RobotPlan technique est vide et sa
source est absente. Les anciennes preuves consommées, validations et préparations
restent conservées ; leur référence est archivée dans l’historique des modifications.
La lecture de provenance n’attribue aucune admissibilité D6 à un travail non compilé.
Un trigger bloque également sa publication. Les versions publiées restent immuables.

## Parcours

1. Dans la création IA, décrire le besoin et demander une preview. Le champ de nom
   de finalisation et son bouton ont été retirés. Un résultat structuré exploitable,
   assemblé ou partiel, est automatiquement conservé en DRAFT après confirmation serveur.
2. Dans la liste des scénarios, cliquer sur **Finaliser**. Une seule action est affichée
   par scénario actif accessible en modification : version DRAFT sélectionnée si applicable,
   sinon dernière version DRAFT. Elle ouvre directement le document de travail, même vide,
   sans exiger de source Robot, sans recréer le scénario ni sa version.
3. Choisir **Modifier en français** ou **Éditeur déterministe**. Les changements de mode
   conservent la saisie non enregistrée. Le nom existant est prérempli.
4. Sélectionner les mots-clés V4 du projet et renseigner les champs de leur signature.
   Ajouter, supprimer ou déplacer les étapes si nécessaire. Cocher les associations
   vérifiées, puis enregistrer. Le serveur valide les paramètres des étapes cochées.
5. Une reformulation enregistrée impose une nouvelle validation des associations
   précédemment validées. Une relance IA produit une proposition comparée au DRAFT
   sauvegardé ; accepter ou refuser explicitement.
6. **Compléter les étapes manquantes avec l’IA** cible les étapes non validées.
   Le contexte inclut la description, les associations verrouillées et les intentions
   concernées ; le service existant fournit le catalogue et ses signatures.
   Une réponse dont le nombre d’intentions ne correspond pas aux emplacements demandés
   est refusée (`AI_STEP_CORRESPONDENCE_UNRESOLVED`). Aucun contenu sauvegardé n’est remplacé.
7. Lorsque toutes les étapes sont validées et enregistrées, **Générer le script Robot
   sans IA** assemble le RobotPlan signé. Poursuivre ensuite avec **validation métier →
   préparation de la source Robot → publication → exécution**, comme auparavant.
   L’assemblage seul ne produit aucune publication et ne lance aucun test.

Un mot-clé absent ou inadapté doit rester non résolu. Le mapper IA existant conserve
ses capacités actuelles ; l’éditeur manuel peut sélectionner les autres mots-clés
certifiés du projet avec les types de paramètres déjà supportés (`TEXT`, `ROUTE`).
Aucun éditeur de code Robot libre n’est ajouté.

## Sauvegarde depuis la preview IA

Le titre initial provient de la description française : espaces normalisés et limite de
120 caractères. Il reste stable pour ce DRAFT et peut être renommé dans l’assistant.
Un identifiant de création est conservé en mémoire par projet pendant la vie du formulaire.
Une erreur réseau réutilise exactement la même commande ; une nouvelle tentative sur un
DRAFT déjà reçu conserve une proposition sur la même version. Le formulaire n’utilise
aucun stockage navigateur. Après rechargement, retrouver les DRAFT déjà créés dans la liste.

Le contrat enrichi HTTP 409 `PREVIEW_NOT_ASSEMBLED` reste un refus d’assemblage. Sa
compréhension structurée et ses diagnostics sont réutilisés sans déclarer la preview
consommable. Les associations importées sont non validées ; les étapes sans mot-clé
restent non résolues. Un HTTP 409 générique sans ces données, une réponse invalide ou une
panne IA reste une erreur explicite et ne déclenche pas une sauvegarde artificielle.
Une erreur de sauvegarde est affichée séparément, en conservant le résultat visible.

Une nouvelle preview sur le même DRAFT ne remplace pas le document sauvegardé : elle
ajoute une proposition liée à sa révision et à son catalogue. L’assistant recharge cette
proposition et permet de la comparer, l’accepter ou la refuser. Les associations manuelles
sont conservées ; une description différente impose la revalidation des étapes validées.
Les conflits 409 de révision restent des refus, sans nouvelle création automatique.

## API et intégrité

- `POST /api/test-projects/{project}/scenario-finalization-drafts` : création DRAFT,
  identifiant de commande stable pour les reprises réseau. Les propositions importées
  sont toujours non validées, quelle que soit leur provenance déclarée par le client.
- Sous `/scenarios/{scenario}/versions/{version}/finalization` : `GET`, `PUT`,
  `POST /proposals`, `POST /accept`, `POST /compile`.
- `POST /preview-proposals` sous cette même route conserve une nouvelle preview sur
  la version existante, sans nouvel appel IA et sans écriture du document courant.
  `GET /finalization` expose la dernière proposition compatible dans `pendingProposal`.
  Ces ajouts ne nécessitent aucune migration supplémentaire après V22.
- Chaque écriture vérifie les droits serveur, le projet, le scénario actif, le statut
  DRAFT et l’absence de réservation V11. Révision et jeton d’édition lient aussi le catalogue.
- L’appel Ollama s’effectue hors des transactions de sauvegarde. Sa réponse est recontrôlée
  avant stockage ; les propositions n’écrasent jamais les étapes actuellement validées.
- Une compilation humaine utilise une preuve HMAC de **schéma 3**, explicitement marquée
  `HUMAN_VALIDATED_CATALOG_1`, exposée comme `HUMAN_STRUCTURED`. Elle n’est pas présentée
  comme la génération naturelle originale. Les schémas 1 et 2 conservent leurs règles.
- L’émetteur serveur de cette preuve est aussi réutilisé pour dériver une V2 depuis
  une version humaine publiée. Le service de versionnement existant conserve la filiation
  et attribue le numéro ; les approbations et publications de la source ne sont pas copiées.
- Les mots-clés, signatures et paramètres sont reconstruits côté serveur, avec le même
  validateur. Catalogue physique V4 et attestation courante sont exigés et liés à la preuve.
  Le générateur `.robot` existant reste employé lors de la préparation.
- Une nouvelle édition invalide l’admissibilité courante, sans effacer les anciens audits.
  Aucun secret ni jeton technique n’est transmis au navigateur.

## Fichiers de cette mission

Sous `EduPilot-ai/src/main/java/com/scholarmba/ai/` :

- Nouveaux `robot/preview/CatalogPlanAssembly.java`, `ScenarioFinalizationService.java`,
  `ScenarioFinalizationController.java`, `HumanCatalogPreviewService.java`.
- Étendus : `robot/preview/DeterministicPreviewProofVerifier.java`,
  `DeterministicPreviewSemanticValidator.java`, `StructuredScenarioVersionService.java`,
  `StructuredScenarioVersionExceptionHandler.java` ;
  `robot/scenario/preparation/ScenarioPreparationRepository.java` ;
  `robot/scenario/provenance/ScenarioProvenanceService.java` ;
  `project/security/LocalOperationAuthorization.java`, `LocalProjectWebSecurity.java`.
- Migration : `src/main/resources/db/test-platform/V22__scenario_finalization_work.sql`.
- Tests : nouveaux `ScenarioFinalizationDocumentTest`, `ScenarioFinalizationControllerTest`,
  `CatalogPlanAssemblyTest` ; étendus `DeterministicVersionPostgresIntegrationTest`,
  `ScenarioProvenanceServiceTest`, `LocalOperationAuthorizationTest`.

Sous `EduPilot-test-web/src/app/` :

- Modèles : `core/models/scenario-provenance.models.ts`,
  `robot-scenario-workflow.models.ts`, `robot-specification.models.ts`.
- Transport : `core/services/robot-scenario-workflow-api.service.ts`.
- Atelier : `features/scenario-workbench/scenario-workbench.component.ts`,
  `scenario-workbench.spec-runner.ts`, `scenario-workbench.state.ts`, `preview-analysis.component.ts`.
- Édition : `features/scenarios/structured-version-editor.component.ts`,
  `structured-version-editor.spec-runner.ts`, `scenario-workflow-center.component.ts`,
  `scenario-workflow-card.component.ts`,
  `scenario-workflow-version-workspace.component.ts`.
- Revue : `features/scenario-library/business-review.contract.ts`,
  `business-review.component.ts`, `business-review.spec-runner.ts`, `scenario-draft.spec-runner.ts`.
- Liste et permissions : `shared/ui/ui.spec-runner.ts` vérifie aussi l’action Finaliser.

Les autres travaux du workspace et l’index existant sont conservés. Aucun commit ni push.

## Fichiers ajustés pour la reprise depuis la liste

Cette simplification prolonge l’assistant existant. Elle modifie les fichiers suivants
(sous les racines indiquées), sans nouvelle migration :

- `EduPilot-test-web/src/app/core/services/robot-scenario-workflow-api.service.ts`.
- `EduPilot-test-web/src/app/features/scenario-workbench/` :
  `scenario-workbench.component.ts`, `scenario-workbench.state.ts`,
  `scenario-workbench.spec-runner.ts`, `preview-analysis.component.ts`.
- `EduPilot-test-web/src/app/features/scenarios/` : `scenario-workflow-card.component.ts`,
  `scenario-workflow-center.component.ts`, `structured-version-editor.component.ts`,
  `structured-version-editor.spec-runner.ts`.
- `EduPilot-test-web/src/app/features/scenario-library/scenario-draft.spec-runner.ts` :
  conservation des tests de l’ancien composant de sauvegarde, via un hôte de test dédié.
- `EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts`.
- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/preview/` :
  `ScenarioFinalizationService.java`, `ScenarioFinalizationController.java`.
- `EduPilot-ai/src/main/java/com/scholarmba/ai/project/security/LocalOperationAuthorization.java`.
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/` :
  `ScenarioFinalizationControllerTest.java`, `DeterministicVersionPostgresIntegrationTest.java`.
- `EduPilot-ai/src/test/java/com/scholarmba/ai/project/security/LocalOperationAuthorizationTest.java`.
- Le présent document.

## Vérification locale Windows

Depuis la racine du dépôt, après revue des modifications :

```powershell
.\integration\EduPilot.ps1 -Command Update
.\integration\EduPilot.ps1 -Command Verify
.\integration\EduPilot.ps1 -Command Verify -Functional
```

Dans `http://127.0.0.1:14300/scenarios`, utiliser un DRAFT de test dédié et effectuer
le parcours ci-dessus. Tester une intention sans mot-clé disponible, la réouverture
après sauvegarde, une proposition refusée, puis la correction du titre en
`Eleves | Scholar MBA`. Vérifier séparément la publication et l’exécution Robot réelle.
Ne pas modifier les scénarios historiques publiés.

`Verify -Functional` vérifie les previews habituelles ; il ne constitue pas une validation
complète de cet assistant. Les tests automatisés de propositions IA sont simulés.
Le Docker Desktop Windows, Ollama réel et le Runner réel nécessitent cette validation locale.

## Résultats exécutés dans le sandbox Linux

Les sources ont été copiées à l’identique dans des répertoires temporaires pour utiliser
Java 21 et des dépendances Angular Linux, sans toucher aux dépendances Windows du dépôt.

| Contrôle | Résultat |
| --- | --- |
| Java hors suites PostgreSQL : `mvn -q -f /tmp/edupilot-multiproject-ai/pom.xml '-Dtest=!*Postgres*' test` | 893 réussis, 1 ignoré (Ollama opt-in), 0 échec |
| PostgreSQL : `mvn -q -f /tmp/edupilot-multiproject-ai/pom.xml -Dtest=DeterministicVersionPostgresIntegrationTest -Dedupilot.deterministic-version.jdbc-url=jdbc:postgresql://127.0.0.1:55483/edupilot_deterministic_version_test test` | 38 réussis sur une base jetable vide |
| Java : `mvn -q -f /tmp/edupilot-multiproject-ai/pom.xml -DskipTests package` | Réussi |
| Angular : `npm run test:unit` dans `/tmp/edupilot-security-web` | 692 réussis, 1 ignoré préexistant, 0 échec |
| Angular après les derniers ajustements : `npm run test:workbench` | 114 réussis, 1 ignoré préexistant |
| Angular : `npm run build` dans le même répertoire | Réussi ; avertissements de fichiers TypeScript inutilisés |
| Configuration : `PYTHONPATH=integration python3 -m unittest test_dev_config test_operations test_secret_acl test_security_context test_ollama_lab_config test_ollama_lab_runner_config` | 64 réussis, 1 ignoré (kustomize absent) |
| Chromium réel, API REST simulées | Sauvegarde automatique après 409 structuré et reprise via Finaliser, champs V4, argument littéral `Eleves \| Scholar MBA`, changements de mode, sauvegarde et refus IA vérifiés ; aucun débordement à 320, 768, 1024, 1280 et 1440 px |
| `git diff --check` et `git diff --cached --check` | Réussis |

Les tests PostgreSQL utilisent des attestations V4 synthétiques signées et des réponses IA
simulées. Ils vérifient les contrôles cryptographiques et les transitions persistées,
sans certifier physiquement des ressources ni appeler un LLM ou un Runner réel.
Le test de catalogue couvre aussi un mot-clé personnalisé à deux paramètres ; les types
éditables restent ceux déjà pris en charge par le catalogue (`TEXT`, `ROUTE`).

La base jetable ne contient aucune donnée de l’environnement EduPilot local.

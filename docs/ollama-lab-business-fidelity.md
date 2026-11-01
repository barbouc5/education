# Étape 34.7 — fidélité des exigences métier

## Modifications ciblées

Le prompt métier conserve son schéma et ses protections. Une consigne finale
rappelle que la navigation ne remplace jamais une vérification, que les valeurs
explicitement attendues doivent être conservées et qu'aucune exigence absente ne
doit être ajoutée. Un exemple métier navigation + titre montre deux étapes, sans
route ni keyword Robot. La valeur `Cours` de l'exemple n'est jamais une valeur par
défaut pour une autre demande.

Le validateur métier existant appelle le contrôle borné
`BusinessRequirementCoverage` après ses vérifications métier et avant le mapping.
Cette intégration conserve le câblage Spring et les DTO existants ; elle bénéficie
aussi à la revérification des preuves de preview via `PreviewValidationService`.
Aucun changement de mapping, d'assembleur, de catalogue, de moteur, de contrat REST,
de certification ou de permission. Aucun champ ajouté au schéma métier.

## Frontière de la règle

Le contrôle reconnaît une vérification positive de titre et une valeur explicitement
attendue (`titre est/vaut…`, valeur entre guillemets ou non, ou `titre … est visible`).
Il compare cette valeur aux assertions associées à une action de vérification du
titre. La mention de la valeur dans la seule navigation ne suffit pas. La valeur
attendue doit être conservée, y compris sa casse ; les espaces extérieurs et
les délimiteurs de citation sont ignorés. Il ne fabrique aucun texte d'assertion.

Lorsqu'une navigation explicite vers une seule page est aussi reconnue, sa cible
est comparée aux actions/données de navigation de la compréhension. Le contrôle
n'utilise pas le catalogue pour compléter la demande ou la réponse du modèle.

| Situation | Diagnostic | Effet |
|---|---|---|
| Vérification/valeur attendue reconnue mais absente, ou navigation reconnue omise | `BUSINESS_REQUIREMENT_OMITTED` | Bloquant, compréhension `INCOMPLETE`, mapping `NOT_EVALUATED`, aucun plan |
| Alternative reconnue dans la demande | `BUSINESS_REQUIREMENT_AMBIGUOUS` | Bloquant, distinct d'une omission démontrée |
| Titre mentionné mais formulation hors des règles, condition/négation, plusieurs contextes de page, ou simple présence sans valeur exacte | `BUSINESS_REQUIREMENT_COVERAGE_NOT_EVALUATED` | Avertissement non bloquant ; aucune garantie de couverture |
| Exigences reconnues conservées | Aucun diagnostic de couverture | Les validations et le mapping ordinaires restent nécessaires |
| Keyword absent du catalogue | Refus de mapping existant | Aucune capacité ajoutée ou inventée |

Les règles ne prouvent pas la fidélité sémantique générale. Les formulations sans
vérification de titre ne relèvent pas de ce contrôle ; elles ne deviennent pas
certifiées fidèles pour autant. Les avertissements hors périmètre demandent une
revue métier lorsque la couverture est importante. Le contrôle ne résout pas toutes
les coréférences, tous les synonymes ou tous les enchaînements de pages.

Les previews existantes sont revérifiées avec ces règles : une ancienne
compréhension dont l'omission est désormais reconnue peut être refusée à la
consommation. Aucune preuve persistée n'est réécrite. Les scénarios, publications,
certifications et exécutions existants ne sont pas modifiés par cette intervention.

## Rejeu de la réponse réelle précédente

La réponse locale gemma2:2b de l'étape 34.6 est conservée comme fixture :
`EduPilot-ai/src/test/resources/ollama/gemma2-course-title-omission.json`.
Elle provient du dossier de capture `20261031T065525Z-a10947a33f0c46d2b987fdbb5028a773`
et contient uniquement la réponse à une demande synthétique, sans secret.
Elle ne conserve que l'ouverture de la page des cours et son assertion d'ouverture.

Avant : compréhension `COMPLETE`, mapping `MAPPED`, plan de navigation seul ; le
harnais final signalait déjà `PLAN_EXPECTATION_MISMATCH`.

Après : le rejeu automatisé avec Ollama simulé produit `INCOMPLETE` et
`BUSINESS_REQUIREMENT_OMITTED`, sans plan. Le test REST retourne 409 et expose le
diagnostic dans le contrat de refus existant, sans persistance ni création DRAFT.
Ce rejeu teste le traitement d'une vraie ancienne réponse ; ce n'est pas une nouvelle
génération réelle avec le prompt renforcé.

## Tests automatisés

Exécution sous JDK 21 avec Maven 3.9.11 hors ligne, dans une copie temporaire du
module (sans `application-local.yml`), sans Spring context réel, PostgreSQL,
Docker, Runner, Ollama ou endpoint Lab. Sélection exacte :

```text
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -o -f /tmp/edupilot-step347-jisabopo/pom.xml -Dtest=BusinessRequirementCoverageTest,TestSpecificationAnalysisServiceTest,BusinessUnderstandingValidatorTest,BusinessToRobotMappingServiceTest,DeterministicRobotPlanAssemblerTest,RobotPlanParserTest,RobotPlanValidatorTest,RobotPlanPreviewServiceTest,RobotPlanPreviewAnalysisContractTest,RobotPlanPreviewControllerTest,DraftScenarioCreationServiceTest,TestSpecificationExceptionHandlerTest,RobotScenarioGenerationServiceTest,RobotScenarioControllerTest,RobotFileGeneratorTest,RestTemplateOllamaClientTest,CertifiedCatalogEligibilityServiceTest,CreatorProjectPermissionsTest,OllamaBusinessUnderstandingLabTest test
```

| Groupe | Réussis |
|---|---:|
| Analyse IA | 47 |
| Couverture bornée et prompt | 22 |
| Validation métier | 25 |
| Mapping | 19 |
| Assemblage | 13 |
| Services/contrats REST preview | 34 |
| Création DRAFT | 21 |
| Parcours historique, parseur, validation Robot, fichier et contrôleur | 52 |
| Client Ollama | 7 |
| V4/V17 | 30 |
| Contrat d'erreur de spécification | 2 |
| **Total réussi** | **272** |

**0 échec, 0 erreur, 1 ignoré** : le test réel Ollama nécessite une activation
explicite. 24 cas ont été ajoutés à la non-régression précédente (22 dans la nouvelle
classe, un rejeu de service et un contrat REST), sans retirer d'assertion existante.

Les huit cas validés sont couverts : navigation + titre conservés, omission réelle,
valeur absente/remplacée, valeur présente dans la navigation seulement, autre
assertion conservée mais titre perdu, navigation seule sans ajout, présence d'un
champ sans valeur inventée, et capacité Robot absente malgré compréhension fidèle.
Les tests complémentaires couvrent ambiguïtés, négations/conditions, limites de
reconnaissance, casse/valeurs citées et le contenu du prompt.

## Validation réelle à effectuer

Un contrôle de connectivité depuis Codex à `/api/tags` échoue toujours avec
`RemoteDisconnected`. **Aucun nouvel essai réel de génération n'a pu être lancé.**
Il n'y a donc encore aucune fréquence mesurée avec le nouveau prompt.

Depuis la racine du dépôt, Windows PowerShell 5.1, Maven et JDK 21 disponibles :

```powershell
powershell.exe -NoProfile -File .\integration\Test-OllamaBusinessPipeline.ps1 -Trials 5
```

Le script conserve le modèle `gemma2:2b` et la configuration publique du Lab. Il
n'utilise pas de `.env` ni de secret et appelle Ollama depuis Windows via loopback.
Il exécute cinq essais séquentiels isolés, chacun avec un seul appel au modèle :
aucune correction automatique, aucun retry d'une réponse refusée. Il continue après
un refus sémantique pour permettre la mesure, mais s'arrête sur panne de transport
ou absence de rapport. Il ne démarre aucun conteneur et ne touche pas au Lab.

Chaque essai conserve prompt, requête, enveloppe HTTP, réponse brute, normalisation
et diagnostics sous `integration/reports/ollama-pipeline/<lot>/trial-N/` (ignorés par
Git). Le fichier `<lot>/summary.json` distingue :

- `COMPLETE` : plan assemblé couvrant navigation `/cours` et titre attendu `Cours`.
- `OMISSION_BLOCKED` : omission reconnue et refusée par le nouveau contrôle.
- `AMBIGUOUS_BLOCKED` ou `BUSINESS_VALIDATION_REFUSED`.
- `MAPPING_REFUSED` et `ASSEMBLY_REFUSED`.
- `EXPECTATION_MISMATCH` : le harnais détecte encore une couverture incorrecte.
- `FORMAT_OR_SCHEMA_ERROR`, `TRANSPORT_ERROR`, `HARNESS_ERROR`.

Le bilan indique les essais demandés et exécutés, leurs catégories, le code Maven
et le chemin de chaque rapport. Un refus conservé reste un échec du test de bout de
chaîne isolée : le script termine en erreur si tous les essais ne sont pas complets,
mais sauvegarde le bilan avant de signaler l'erreur.

Les fréquences observées se calculent sur les essais réellement exécutés, en
séparant les pannes de transport des refus métier. Avec `temperature=0`, des essais
identiques peuvent être fortement corrélés ; cinq succès ne démontrent pas une
fiabilité générale. Il faudra ensuite varier les demandes et valeurs attendues
pour rechercher notamment une recopie indue du titre de l'exemple du prompt.

Ce protocole reste un test de composants avec catalogue mémoire non certifié,
pas une admission V4/V17, une preview persistée ou un DRAFT réel. Les contrôles de
certification restent des prérequis pour ces futures étapes. L'exécution PowerShell
et les nouveaux essais réels ne sont pas validés depuis Codex ; attendre les
rapports locaux avant toute correction supplémentaire.

## Fichiers concernés

- Production : `BusinessUnderstandingPromptBuilder.java`,
  `BusinessUnderstandingValidator.java`, nouveau `BusinessRequirementCoverage.java`.
- Tests : nouveau `BusinessRequirementCoverageTest.java`,
  `TestSpecificationAnalysisServiceTest.java`, `RobotPlanPreviewAnalysisContractTest.java`.
- Fixture : `src/test/resources/ollama/gemma2-course-title-omission.json`.
- Protocole : `integration/Test-OllamaBusinessPipeline.ps1`, cette documentation et
  mise à jour du guide `ollama-lab-real-business-pipeline.md`.

Aucune modification P3.7, V4, V17, SQL, catalogue Robot, Runner, migration ou
application Angular. Aucun déploiement ou certification lancé.

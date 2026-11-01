# Étape 34.9 — Validation du nom Robot

## Correction

Les cinq réponses gemma2:2b capturées transmettaient le même nom :

`Ouvrir la page des cours et vérifier que son titre est « Cours »`

La liste de caractères de `RobotPlanValidator` acceptait déjà les accents mais
refusait les guillemets français. Elle était commune au nom et aux arguments.
La validation utilise maintenant deux listes distinctes : seuls les noms gagnent
les caractères `« » “ ”`. La politique des arguments reste identique.

Les contrôles communs restent appliqués : longueur maximale, espaces externes,
variables Robot, contrôles, sauts de ligne, tabulations et séparateurs de cellules.
Les autres caractères hors liste restent refusés, notamment les séparateurs
Unicode, caractères bidirectionnels, antislashs et guillemets doubles ASCII.

Le nom original reste dans `RobotPlan.name` et dans la source Robot. Le fichier
reste normalisé en ASCII :
`ouvrir-la-page-des-cours-et-verifier-que-son-titre-est-cours.robot`.
Ni le générateur, ni le publisher, ni le confinement des artefacts ne changent.

## Fichiers de cette intervention

- `EduPilot-ai/src/main/java/com/scholarmba/ai/robot/service/RobotPlanValidator.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/service/RobotPlanValidatorTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/service/RobotFileGeneratorTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/service/RobotSuitePublisherTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/specification/CapturedOllamaRobotNameReplayTest.java`
- `EduPilot-ai/src/test/resources/ollama/robot-name/trial-{1..5}.json`
- Ce compte rendu.

Les cinq fixtures contiennent les réponses originales, vérifiées identiques aux
captures de `integration/reports/ollama-pipeline/20261031T073142Z-132617bd2e0d4f79b807d41bfae3f0ca/trial-N/ollama-response.txt`.
Le rejeu appelle le service d'analyse réel avec un client Ollama simulé et un
catalogue en mémoire. Il vérifie compréhension, mapping, assemblage, nom conservé,
source et fichier, avec exactement les deux étapes `/cours` et titre `Cours`.
Il ne constitue pas une admission V4.

## Résultats

| Vérification | Réussis | Échecs d'assertion | Erreurs | Ignorés |
|---|---:|---:|---:|---:|
| Nouveaux tests avec ancien validateur, avant correction | 37 | 21 | 2 | 0 |
| Suite ciblée après correction | 79 | 0 | 0 | 0 |
| Non-régression IA, incluant la suite ciblée | 337 | 0 | 0 | 1 |

Les 23 échecs/erreurs initiaux correspondent au nom rejeté, y compris les cinq
rejeux et les tests d'arguments qui échouaient prématurément sur le nom.
46 nouveaux cas de test sont ajoutés ; le test existant du publisher couvre
également davantage de noms de fichiers interdits.
Les nombres des deux suites après correction ne doivent pas être additionnés.
Le seul test ignoré est `OllamaBusinessUnderstandingLabTest`, conditionné par
`edupilot.lab.ollama.enabled=true`, non activé ici.

Exécution sous JDK 21, Maven 3.9.11 hors ligne, sur une copie temporaire du module
dans `/tmp/edupilot-step349-1hprpy1z`, sans la configuration locale ignorée.
Commandes exécutées (préfixe commun à chaque sélection ci-dessous) :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -o -f /tmp/edupilot-step349-1hprpy1z/pom.xml -Dtest=<selection> test
```

Sélection avant correction :

```text
RobotPlanValidatorTest,RobotFileGeneratorTest,CapturedOllamaRobotNameReplayTest
```

Sélection ciblée après correction :

```text
RobotPlanValidatorTest,RobotFileGeneratorTest,RobotSuitePublisherTest,RobotSuiteStorageArchitectureTest,CapturedOllamaRobotNameReplayTest
```

Sélection de non-régression :

```text
BusinessRequirementCoverageTest,TestSpecificationAnalysisServiceTest,BusinessUnderstandingValidatorTest,BusinessToRobotMappingServiceTest,DeterministicRobotPlanAssemblerTest,RobotPlanParserTest,RobotPlanValidatorTest,RobotPlanPreviewServiceTest,RobotPlanPreviewAnalysisContractTest,RobotPlanPreviewControllerTest,DraftScenarioCreationServiceTest,TestSpecificationExceptionHandlerTest,RobotScenarioGenerationServiceTest,RobotScenarioControllerTest,RobotFileGeneratorTest,RestTemplateOllamaClientTest,CertifiedCatalogEligibilityServiceTest,CreatorProjectPermissionsTest,OllamaBusinessUnderstandingLabTest,CapturedOllamaRobotNameReplayTest,RobotSuitePublisherTest,RobotSuiteStorageArchitectureTest
```

Les suites historiques de génération, parsing, preview et REST passent également.
`git diff --check` sur les fichiers suivis de cette intervention est propre ; les
nouveaux fichiers de tests et fixtures sont aussi vérifiés sans espaces finaux.

## Limites

Aucun nouvel appel Ollama, aucun Robot, Runner, conteneur ou accès PostgreSQL.
Aucun changement P3.7, V4/V17, prompt, mapping, catalogue ou certification.
Le rejeu de réponses réelles est un test automatisé hors ligne, pas un nouveau
test du modèle ni une validation Preview → DRAFT ou une exécution Robot réelle.

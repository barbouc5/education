# EduPilot 6.3.4 — Assemblage déterministe du RobotPlan

## Périmètre

Cette phase construit un aperçu `RobotPlan` depuis une compréhension métier validée et le mapping
déterministe 6.3.2/6.3.3. Elle ne sollicite pas Ollama, ne relit pas la base, ne génère aucun fichier
`.robot` et ne crée, publie ou exécute aucun scénario.

Les contrats JSON historiques de `RobotPlan` et `RobotStep` ne sont pas modifiés. Le résultat est
ajouté au champ nullable `robotPlanAssembly` de `TestSpecificationResponse`. Les constructeurs
historiques produisent toujours une réponse sans ce champ.

## Contrats ajoutés

- `DeterministicRobotPlanAssembler` : assembleur pur vis-à-vis de l'infrastructure ; ses seules
  dépendances sont `RobotCapabilityRegistry` et `RobotPlanValidator`.
- `RobotPlanAssemblyResult` : statut `ASSEMBLED` ou `NOT_ASSEMBLED`, plan éventuel, contexte de
  version, traces et diagnostics.
- `RobotPlanStepTrace` : relie `businessStepIndex` à `robotStepIndex` avec la capacité, le mot-clé
  exact du registre, la règle de mapping et les assertions consommées.
- `BusinessAssertionReference` et `AssertionScope` : références anonymes `STEP` ou `GLOBAL` ; le
  texte métier n'est pas dupliqué dans les diagnostics.
- `RobotPlanAssemblyIssue` : code déterministe, index d'étape éventuel, référence d'assertion
  éventuelle et message sans donnée métier.

Un résultat `ASSEMBLED` contient obligatoirement un plan complet, une trace par instruction et
aucun diagnostic d'échec. Un résultat `NOT_ASSEMBLED` impose `plan = null` et une liste de traces
vide : aucun plan partiel n'est exposé.

## Provenance produite par le mapping

`BusinessToRobotMappingService.MappingResult` conserve désormais :

- `projectId` et `catalogVersion` ;
- `registryVersion` (`6.3.3`) et `mappingRulesetVersion` (`6.3.2`) ;
- l'instance immuable de `ProjectRobotCatalogSnapshot` utilisée pour le mapping, non sérialisée ;
- pour chaque étape résolue : index métier, capacité, mot-clé exact, arguments, `ruleId` et
  références des assertions consommées ;
- les assertions exécutables reconnues mais non attribuées ou attribuées à plusieurs étapes.

La provenance des titres et du shell est établie dans le mapper, là où les règles sémantiques sont
appliquées. L'assembleur ne relit pas les textes d'action ou d'assertion pour en déduire une route,
un titre, un argument ou un mot-clé.

## Conditions d'assemblage

L'assemblage est accepté seulement si toutes les conditions suivantes sont satisfaites :

1. `BusinessUnderstandingValidationResult.complete()` est vrai ;
2. le mapping global et chaque diagnostic d'étape sont `MAPPED`, sans blocker ;
3. chaque étape métier possède exactement un mapping, dans le même ordre, sans index absent,
   dupliqué ou hors limites ;
4. projet, version du catalogue, version du registre et version du ruleset correspondent ;
5. le snapshot est exactement la même instance que celle utilisée pendant le mapping ;
6. chaque capacité existe dans le registre fermé et son nom Robot correspond au binding serveur ;
7. le mot-clé est unique dans le snapshot et sa signature ainsi que ses valeurs sont revérifiées ;
8. toutes les références d'assertions sont valides, et aucune assertion exécutable n'est non
   attribuée ou ambiguë ;
9. le `RobotPlan` final passe `RobotPlanValidator` sans normalisation silencieuse.

Le nom du plan est l'intention métier déjà validée. Les instructions utilisent exclusivement les
bindings et arguments déjà résolus. `keywordCandidate`, le contexte RAG et les valeurs proposées
par un client ne sont jamais des autorités de construction.

## Diagnostics d'assemblage

Les codes principaux sont :

- `UNDERSTANDING_NOT_COMPLETE` ;
- `MAPPING_NOT_COMPLETE` ;
- `STEP_MAPPING_MISSING`, `STEP_MAPPING_DUPLICATE`, `STEP_MAPPING_ORDER_INVALID` ;
- `MAPPING_PROVENANCE_MISSING` ;
- `ASSERTION_REFERENCE_INVALID`, `ASSERTION_UNATTRIBUTED`, `ASSERTION_AMBIGUOUS` ;
- `PROJECT_MISMATCH`, `CATALOG_VERSION_MISMATCH`, `CATALOG_SNAPSHOT_MISMATCH` ;
- `REGISTRY_VERSION_MISMATCH`, `MAPPING_RULESET_VERSION_MISMATCH` ;
- `BINDING_MISMATCH`, `ARGUMENT_INVALID`, `PLAN_INVALID`.

Un échec force `generationAllowed=false`. Un succès permet `generationAllowed=true` uniquement au
sens « aperçu complet prêt pour une future création DRAFT ». Il ne constitue jamais une
autorisation de publier ou d'exécuter.

## Compatibilité et sécurité

- `RobotPlan` et `RobotStep` gardent strictement leur forme JSON existante.
- `robotPlanAssembly` est absent pour les constructeurs historiques et additif pour le pipeline
  moderne.
- Le chargement certifié 6.3.3 reste effectué avant l'unique appel Ollama.
- L'assembleur n'a aucune dépendance vers un repository, un Runner, un publisher,
  `RobotScenarioGenerationService`, `RobotPlanParser` ou `RobotFileGenerator`.
- Aucune donnée n'est écrite par ce flux.

## Validation

Depuis `EduPilot-ai`, avec Java 21 :

```powershell
mvn -DskipTests compile

mvn "-Dtest=DeterministicRobotPlanAssemblerTest,BusinessToRobotMappingServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,RobotPlanValidatorTest,RobotPlanParserTest,RobotFileGeneratorTest" test

mvn "-Dtest=com.scholarmba.ai.robot.specification.*Test" test

mvn "-Dtest=CertifiedCatalogEligibilityServiceTest,RobotCapabilityRegistryTest,ProjectRobotCatalogServiceTest,CertificationRepositoryTest,RobotCatalogCertificationServiceTest,RobotCatalogPhysicalProofServiceTest,CertificationVerifierTest,TestSpecificationExceptionHandlerTest,RobotScenarioControllerTest,RobotScenarioGenerationServiceTest,RobotScenarioManagementServiceTest,RobotPlanValidatorTest,RobotPlanParserTest,RobotFileGeneratorTest" test

mvn "-Dtest=RobotRunnerContextTest" test
```

Le test `CertificationRepositoryPostgresIntegrationTest` nécessite Docker/Testcontainers et reste
hors de cette validation sans Docker. Il doit utiliser uniquement une base éphémère et ne jamais
pointer vers `edupilot-it`.

## Réserves conservées

La phase ne traite pas le diagnostic de version snapshot/vue administrative de 6.3.3, la durée
opérationnelle de 15 minutes des attestations V4 ni la validation PostgreSQL/Testcontainers
restante. Le raccordement à une création DRAFT persistante appartient à la phase 6.3.5.

## Critères GO vers 6.3.5

- toutes les batteries unitaires ciblées 6.3.2 à 6.3.4 sont vertes ;
- aucun chemin ne produit un plan partiel ;
- la compatibilité JSON historique est démontrée ;
- les refus projet/version/snapshot/registre/binding/assertion sont couverts ;
- aucune dépendance d'écriture ou d'exécution n'est introduite ;
- la limite Testcontainers est explicitement reportée et n'est pas présentée comme validée.

# Phase 6.1.3 — Mapping sémantique métier vers Robot

## Décision d’architecture

`BusinessTestUnderstanding` reste entièrement indépendant de Robot Framework.
Ollama fournit des actions métier, des données et des observations ; il ne reçoit
ni n’émet de nom de mot-clé Robot. La résolution est réalisée après validation,
par `BusinessToRobotMappingService`.

Le jeu de règles déterministes est versionné en code par
`BusinessToRobotMappingService.RULESET_VERSION` (`6.1.3`). Les règles appliquées
sont retournées via `mappingRuleIds` :

| Identifiant | Formulations reconnues | Résolution certifiée |
|---|---|---|
| `SEMANTIC_NAVIGATION_V1` | ouvrir, aller, naviguer, accéder + cible de page française | `Aller a la page EduPilot` avec route autorisée |
| `SEMANTIC_PAGE_TITLE_V1` | vérifier, contrôler, valider, confirmer + titre/title | `Verifier le titre de page` avec titre explicite |
| `SEMANTIC_SHELL_V1` | verbe de vérification + shell | `Verifier le shell EduPilot` |

Les synonymes ne sont jamais des mots-clés exécutables. Une règle ne propose un
résultat que si le mot-clé exact est présent dans le catalogue du projet. Après
résolution, l’arité, les valeurs autorisées, les tailles et la version du
catalogue restent vérifiées. Une absence de capacité, une ambiguïté ou un
argument invalide ne peuvent donc jamais produire un scénario autorisé.

## Statuts et traçabilité

`understandingStatus` est issu de la validation métier et reste indépendant de
`mappingStatus`. Les valeurs de mapping ajoutées sont
`CAPABILITY_NOT_CERTIFIED`, `MAPPING_AMBIGUOUS` et
`MAPPING_ARGUMENT_INVALID`; un mapping complet vaut `MAPPED`.
`generationAllowed` demeure vrai seulement si la compréhension est complète,
le mapping est `MAPPED` et aucune issue bloquante n’est présente.

Le banc PowerShell conserve par cas les statuts, les codes bloquants,
`mappingRuleIds` et la durée. Il ne stocke pas le JSON brut Ollama, les secrets
ou des données supplémentaires. Les champs existants de l’API sont conservés;
`mappingRuleIds` est additif.

## Validation locale (PowerShell 5.1)

Ces commandes ne déploient rien. La première suppose Maven disponible dans
`PATH`; le script de qualité sans `-ConfirmRun` est un préflight lecture seule.

```powershell
Set-Location D:\dev\IA\EduPilot-project\EduPilot-ai
mvn test "-Dtest=BusinessToRobotMappingServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,BusinessUnderstandingValidatorTest"

Set-Location D:\dev\IA\EduPilot-project
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1
```

Pour exécuter la campagne réelle contre une instance `edupilot-it` déjà active
(sans déploiement), fournir le jeton par variable d’environnement et confirmer
explicitement l’appel réseau :

```powershell
$env:IT_EDUPILOT_ADMIN_TOKEN = '<jeton>'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -ApiBaseUrl http://127.0.0.1:18082
```

Le corpus de 15 cas et le seuil de 85 % ne sont pas modifiés.

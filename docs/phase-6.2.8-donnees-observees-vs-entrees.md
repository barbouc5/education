# Phase 6.2.8 — données observées et données d'entrée

## Problème corrigé

Pour « Consulter le cours de français et vérifier que son niveau et son enseignant sont renseignés », `gemma2:2b` confondait les champs observés (`niveau`, `enseignant`) avec des données d'entrée et les déclarait également manquants. Cette interprétation demandait à tort les valeurs que le test doit précisément découvrir.

Le contrat sémantique distingue désormais :

- donnée d'entrée : `français`, utilisée pour identifier le cours ;
- valeurs observées : `niveau` et `enseignant` ;
- assertions : niveau renseigné et enseignant renseigné ;
- information manquante : uniquement une valeur nécessaire pour définir un résultat exact, si elle n'est pas fournie.

Une vérification « renseigné », « présent » ou « non vide » ne requiert aucune valeur attendue exacte. À l'inverse, « vérifier que le statut correspond à la valeur attendue » reste incomplet si cette valeur n'est pas précisée.

## Implémentation

Le prompt donne les règles et un exemple JSON complet adaptés au petit modèle. Le validateur confronte de façon déterministe `missingInformation` et les questions de clarification à la demande source et aux assertions. Il ignore un faux manque seulement si les trois conditions suivantes sont réunies :

1. la demande source associe le champ à une vérification `renseigné`, `présent` ou `non vide` ;
2. une assertion produite associe ce même champ à la même vérification d'existence ;
3. le manque déclaré ne réclame pas une `valeur exacte`, une `valeur attendue` ou un `résultat attendu`.

Seules les questions relatives à ces faux manques sont retirées. Les données d'entrée absentes, ambiguïtés, valeurs exactes absentes, injections et fuites RAG restent bloquantes.

Une étape préparatoire peut ne pas porter d'assertion locale lorsque des assertions globales explicites existent. Pour une réponse à étape unique, une assertion globale explicite peut être recopiée dans l'étape vide sans créer de fait métier.

La séparation Robot est inchangée : la demande peut être `understandingStatus=COMPLETE` et `mappingStatus=CAPABILITY_NOT_CERTIFIED`, tandis que `generationAllowed=false` reste obligatoire.

Le scoreur additionne déjà `steps[].data` et `testData`; aucun défaut n'a été identifié et son algorithme n'est donc pas modifié.

## Validation Windows

```powershell
Set-Location D:\dev\IA\EduPilot-project
mvn -f .\EduPilot-ai\pom.xml test
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Compare-BusinessUnderstandingRag.ps1 -SelfTest
```

Après revue explicite des tests seulement, la procédure isolée existante peut reconstruire et recréer uniquement le service AI. Cette commande n'a pas été exécutée pendant l'implémentation :

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Deploy-BusinessUnderstanding-Isolated.ps1 `
  -ConfirmDeploy -RagMode On
```

Valider ensuite uniquement le cas de référence, sans lancer automatiquement le corpus complet :

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 `
  -ConfirmRun -RagMode On -CaseId data-course -TimeoutSeconds 180
```

Critères : HTTP 200, `understandingStatus=COMPLETE`, aucune clarification demandant la valeur du niveau ou le nom de l'enseignant, entrée `français` conservée, mapping Robot encore bloqué si non certifié, et `generationAllowed=false`.

Le résultat réel dépend encore de la sortie de `gemma2:2b`. Le validateur corrige les faux manques de valeurs observées, mais il n'invente ni une donnée d'entrée que le modèle aurait omise ni une valeur exacte absente de la demande.

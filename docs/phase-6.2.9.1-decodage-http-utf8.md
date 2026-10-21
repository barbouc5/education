# Phase 6.2.9.1 — décodage HTTP UTF-8 du scoreur

## Diagnostic

La requête du scoreur était déjà sérialisée puis envoyée sous forme d'octets UTF-8. En revanche, `Invoke-Analysis` désérialisait `$w.Content`, valeur préalablement décodée automatiquement par `Invoke-WebRequest` sous Windows PowerShell 5.1. Ce chemin peut transformer `français` en `franÃ§ais` avant `ConvertFrom-Json`.

Le défaut explique directement un `Data=0` lorsque le corpus attend `français` mais que `steps[].data` ou `testData` contient la forme corrompue. La normalisation Unicode ne peut pas réparer un mojibake : `français` devient `francais`, tandis que `franÃ§ais` produit d'autres jetons.

## Correction

`Invoke-Analysis` lit désormais exclusivement `RawContentStream`, repositionne le flux au début, copie ses octets et les décode avec `[System.Text.Encoding]::UTF8` avant `ConvertFrom-Json`. La position initiale du flux est restaurée. Un BOM UTF-8 éventuel est retiré.

Le statut HTTP, les délais, les catégories `TIMEOUT`, `NETWORK`, `HTTP`, `JSON` et `VALIDATION`, les rapports partiels et la politique d'arrêt restent inchangés. L'absence d'un flux brut lisible et repositionnable est classée comme réponse JSON inexploitable ; le script ne revient jamais silencieusement à `.Content`.

Les selftests utilisent un flux HTTP en mémoire dont `.Content` contient volontairement `franÃ§ais`. Ils vérifient que les octets donnent exactement `français`, `é` et `ç`, puis qu'une réponse `data-course` passée par ce même décodage produit `DataMatchedCount=1` et `Data=1`.

`ScoringEvidence` conserve seulement des comptages, longueurs, booléens et SHA-256. Aucun texte métier, token ou contenu HTTP n'y est ajouté. Le corpus et les rapports historiques restent inchangés.

## Validation Windows PowerShell 5.1

Sans appel réseau :

```powershell
Set-Location D:\dev\IA\EduPilot-project
git diff --check
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File .\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File .\integration\Compare-BusinessUnderstandingRag.ps1 -SelfTest
```

Après validation et déploiement explicitement autorisé, une mesure réelle peut rester limitée à `data-course` :

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File .\integration\Test-BusinessUnderstandingQuality.ps1 `
  -ConfirmRun -RagMode On -CaseId data-course -Repeats 3 -TimeoutSeconds 180
```

Cette dernière commande n'a pas été exécutée pendant l'implémentation.

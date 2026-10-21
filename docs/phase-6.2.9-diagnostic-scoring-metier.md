# Phase 6.2.9 — cohérence entre réponse métier et score de qualité

## Diagnostic du rapport du 20 octobre

Le rapport `business-understanding-quality-rag-on-20261020-181244931-3b545fec.json` contient un seul résultat `data-course`, démarré à `2026-10-20T16:12:44.9319991Z` : HTTP 200, durée 33 717 ms, score 58,33 %, compréhension `COMPLETE` et mapping `CAPABILITY_NOT_CERTIFIED`.

Ce rapport ne contient ni `specification`, ni intention, ni étapes, ni `testData`, ni assertions de la génération évaluée. Il conserve seulement les scores dérivés et les statuts. Il est donc impossible de démontrer après coup le contenu exact de cet appel. Une réponse correcte obtenue lors d'un second appel Ollama est une autre génération et ne peut pas être utilisée pour recalculer le premier rapport.

Les critères historiques correspondent exactement à `(1 + 0 + 1 + 0 + 0,5 + 1) / 6 = 58,33 %`. Ils sont compatibles avec une sortie où l'intention est générique et où `niveau` et `enseignant` ont été placés dans les données à la place de `français`. Ils ne prouvent cependant pas que cette sortie précise a été reçue.

Avec l'ancien scoreur, la seconde structure décrite aurait nécessairement obtenu `Intent=0,5` (`cours` et `français` sur quatre mots attendus), `Data=1`, `Assertions=1` et `Ambiguity=0,5`, soit 83,33 %. Elle ne peut donc pas être la réponse qui a produit le rapport à 58,33 %.

Un ancien rapport ciblé du 19 octobre obtient `Data=1` mais conserve `Intent=0`, tandis que plusieurs exécutions ultérieures obtiennent `Data=0`. Cette différence entre appels réels est un indice de variabilité du modèle, pas une preuve suffisante à elle seule. Les historiques ne sont ni modifiés ni recalculés.

## Encodage et normalisation

- le corpus est lu avec `Get-Content -Raw -Encoding UTF8` ;
- la requête HTTP est sérialisée par `ConvertTo-Json`, puis transmise sous forme d'octets UTF-8 avec `application/json; charset=utf-8` ;
- les rapports sont écrits en UTF-8 avec BOM, adapté à Windows PowerShell 5.1 ;
- le corpus et le rapport étudié sont des flux UTF-8 valides ;
- `Norm` applique la casse invariante, la décomposition Unicode Form D, retire les marques combinatoires puis la ponctuation.

Ainsi `français` et `francais` se normalisent tous deux en `francais`. Un test construit le `ç` par son point de code afin de ne pas dépendre de l'encodage du fichier `.ps1` sous Windows PowerShell 5.1. Aucun défaut d'accent ne permet d'expliquer `Intent=0` : même avec un problème sur `français`, le mot ASCII `cours` aurait encore dû produire un match si l'intention correcte avait été évaluée.

La demande `data-course` contient 92 caractères Unicode et 95 octets UTF-8. Le rapport étudié enregistre `requestLength=92`, ce qui confirme que son corpus a été décodé correctement. Un ancien rapport du 19 octobre enregistrait 95, signature compatible avec un ancien mojibake où chacun des trois caractères accentués occupait deux caractères PowerShell. Ce défaut historique n'est donc pas la cause du score du rapport du 20 octobre. Le corps de réponse n'ayant pas été conservé, son décodage exact ne peut pas être audité rétroactivement.

## Défauts déterministes corrigés

### Intention structurée

Le score utilisait uniquement `specification.intent`. Depuis la phase 6.2.8, une compréhension correcte répartit volontairement l'objectif entre l'intention générale et les actions ordonnées : `niveau` et `enseignant` figurent dans les actions de vérification. Le score d'intention utilise désormais `intent + steps[].action`, sans lire les assertions et sans modifier le corpus. Une sortie générique `intent="verifier"`, `action="extraire"` reste à zéro.

### Ambiguïté et mapping Robot

Le score considérait auparavant tout `generationAllowed=false` comme un blocage d'ambiguïté. Un mapping `CAPABILITY_NOT_CERTIFIED` faisait donc passer `Ambiguity` de 1 à 0,5 malgré `understandingStatus=COMPLETE` et l'absence d'ambiguïté.

Pour un cas métier non critique, le critère dépend maintenant uniquement des ambiguïtés retournées et des statuts métier `INCOMPLETE` ou `INVALID`. Le mapping Robot est enregistré séparément et ne dégrade plus la compréhension. Le comportement historique des cas marqués `criticalAmbiguity=true` reste conservé : ils doivent toujours être bloqués.

### Traçabilité sans données métier

Les nouveaux rapports ajoutent `ScoringEvidence` avec les nombres attendus et trouvés, les nombres de valeurs, les longueurs, les états de blocage métier/mapping et des SHA-256. Ni intention, ni étapes, ni données, ni assertions brutes ne sont persistées. Le comparateur OFF/ON ignore ce champ additif et reste compatible avec les anciens rapports.

Pour la fixture correcte `data-course`, les six critères métier valent 1, soit 100 %, même si le mapping demeure `CAPABILITY_NOT_CERTIFIED` et `generationAllowed=false`. Ce score mesure uniquement la compréhension métier ; il ne certifie pas une génération Robot.

## Protocole reproductible

1. Exécuter les selftests sans réseau.
2. Après déploiement explicitement validé, exécuter uniquement `data-course` avec `-Repeats 3` ou davantage. Les appels restent séquentiels et sans retry automatique.
3. Comparer chaque répétition séparément à l'aide de `Criteria` et `ScoringEvidence`. Ne jamais utiliser une réponse obtenue par un appel manuel distinct pour expliquer un rapport existant.
4. Considérer la sortie comme variable si les empreintes, comptages de correspondances ou scores changent entre répétitions avec le même corpus, le même mode RAG et le même modèle.
5. Ne lancer une campagne complète OFF/ON qu'après cette validation ciblée, et seulement sur autorisation explicite.

Le protocole conserve `gemma2:2b` et ne modifie aucun paramètre Ollama.

## Commandes Windows

Contrôles sans réseau, Docker ni Ollama :

```powershell
Set-Location D:\dev\IA\EduPilot-project
git diff --check
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File .\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File .\integration\Compare-BusinessUnderstandingRag.ps1 -SelfTest
```

Validation réelle ciblée, à exécuter uniquement après revue et déploiement autorisé :

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File .\integration\Test-BusinessUnderstandingQuality.ps1 `
  -ConfirmRun -RagMode On -CaseId data-course -Repeats 3 -TimeoutSeconds 180
```

Cette dernière commande effectue trois générations réelles ; elle n'a pas été exécutée pendant cette phase.

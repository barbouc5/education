# EduPilot 6.2.1 — Fiabilisation du RAG métier

## Cause confirmée

Le contexte RAG injectait les identifiants de traçabilité sous la forme
`[catalog:...]` directement dans le prompt. Avec `gemma2:2b`, ces chaînes ont
été recopiées dans des champs de compréhension métier. Ce n'est ni une capacité
Robot reconnue ni une donnée métier. Avant ce lot, cette contamination pouvait
être traitée comme une compréhension structurellement valide.

Le code HTTP `502 AI_RESPONSE_INVALID` est émis lorsque
`TestSpecificationAnalysisService` ne peut pas analyser le JSON retourné,
normaliser `steps[].data`, ou désérialiser la structure attendue. Le contrat
HTTP public reste volontairement inchangé. Les diagnostics internes sûrs
identifient désormais `JSON_PARSE`, `JSON_ROOT`, `JSON_STRUCTURE` ou
`PIPELINE`, avec type d'exception, longueurs et SHA-256 seulement : ni prompt,
ni réponse, ni donnée métier, ni secret ne sont journalisés.

## Corrections

1. Les identifiants stables restent dans les métadonnées de réponse RAG, mais
   sont exclus du prompt. Le modèle reçoit seulement des références de capacité
   descriptives, dans une balise dédiée.
2. Le prompt interdit explicitement de recopier des identifiants/catalogues ou
   des libellés de référence dans toute sortie métier.
3. `BusinessUnderstandingValidator` détecte déterministiquement une référence
   de catalogue dans tous les champs métier : intention, préconditions,
   action/données/assertion d'étape, données de test, assertions, ambiguïtés,
   questions, hypothèses et informations manquantes.
4. Toute détection produit `RAG_REFERENCE_LEAK`, `understandingStatus=INVALID`,
   `generationAllowed=false` et une question de reformulation. Rien n'est
   supprimé ou réécrit silencieusement. Le mapping reste une étape distincte et
   ne peut jamais certifier un mot-clé inventé.

## Compatibilité et limites

- RAG OFF conserve le constructeur et le flux historiques : aucune connaissance
  n'est injectée.
- Aucun paramètre Ollama, catalogue V3, migration Flyway, donnée PostgreSQL,
  volume ou rapport Robot n'est modifié.
- Une réponse JSON invalide conserve le 502 `AI_RESPONSE_INVALID`; une réponse
  JSON valide mais contaminée retourne la réponse métier bloquée (HTTP 200),
  conformément au contrat de validation existant.
- La catégorie `PIPELINE` signale une cause non classée ; elle n'est pas une
  preuve que le modèle ou le RAG est en cause. Les logs Ollama corrélés restent
  nécessaires pour diagnostiquer un HTTP 500 du moteur.

## Tests ajoutés ou conservés

- contexte RAG descriptif sans identifiant catalogue exposé ;
- refus de chaque emplacement métier contaminé ;
- réponse contaminée bloquée sans transformation de sens ;
- catégories JSON parse/structure/racine ;
- JSON invalide et structure valide mais incomplète ;
- ambiguïté, mapping certifié et capacité absente ;
- injection via connaissance rejetée ;
- compatibilité RAG OFF.

## Validation Windows PowerShell 5.1

```powershell
Set-Location .\EduPilot-ai
mvn test '-Dtest=BusinessUnderstandingValidatorTest,TestSpecificationAnalysisServiceTest'
mvn test
git diff --check
```

Ne pas déployer avant validation. La campagne RAG ON doit ensuite être lancée
explicitement, hors de ce lot, avec les scripts existants et sans modifier le
corpus ni le seuil de qualité.

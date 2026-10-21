# Phase 6.1.2 — Fiabilité LLM et séparation métier / Robot

## Séparation des responsabilités

`BusinessTestUnderstanding` représente uniquement la compréhension métier :
intention, préconditions, étapes, données, assertions, ambiguïtés, questions,
hypothèses et informations manquantes. Il ne contient aucun nom de mot-clé,
commande ou chemin Robot.

`BusinessUnderstandingValidator` est déterministe et indépendant d'Ollama. Il
produit les statuts `COMPLETE`, `INCOMPLETE` ou `INVALID`, ainsi que les
problèmes bloquants et questions de clarification. Une ambiguïté ou une donnée
indispensable absente ne peut jamais autoriser une génération.

`BusinessToRobotMappingService` matérialise la frontière avec le catalogue
certifié. Il ne fabrique aucun mot-clé ; en l'absence de correspondance
explicite, le résultat reste bloqué (`UNMAPPED`). Une future implémentation
pourra enrichir cette étape sans introduire RAG dans cette phase.

Les DTO et services historiques de `TestSpecificationAnalysisService` restent
compatibles avec l'endpoint existant pendant la transition. Aucun scénario,
version, exécution ou rapport n'est créé par l'analyse.

## Fiabilité Ollama

`RestTemplateOllamaClient` utilise `stream=false`, `format=json` et une
température nulle. Cette option garantit une réponse JSON syntaxique lorsque
le serveur Ollama la respecte, mais ne garantit pas le schéma métier pour tous
les modèles, notamment `gemma2:2b`. Une réponse malformée, tronquée ou de type
incompatible reste une erreur `AI_RESPONSE_INVALID`; elle n'est jamais
normalisée en scénario valide.

Les logs de rejet ne contiennent pas le prompt ni la réponse brute : seulement
la classe d'erreur, les longueurs, une empreinte SHA-256 et le chemin Jackson
éventuel.

## Évaluation

Le corpus de 15 demandes reste inchangé. Le banc
`integration/Test-BusinessUnderstandingQuality.ps1` distingue désormais :

- `HTTP` : statut non-200, score sémantique nul ;
- `JSON` : corps non décodable, score nul ;
- `BUSINESS` : JSON 200 mais compréhension ou validation métier bloquée.

Le seuil GO reste fixé à 85 %, avec zéro invention acceptée et 100 % des
ambiguïtés critiques détectées. Les campagnes réelles doivent être exécutées
depuis Windows sur `edupilot-it`; aucune validation GO n'est déclarée depuis
le Sandbox.

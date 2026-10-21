# Phase 6.2, lot 1 — RAG métier et catalogue Robot certifié

## Diagnostic préalable et correction mesurable séparément

La campagne 07:59 montre 0 compréhension complète, 0 mapping complet, 7
`ASSERTIONS_REQUIRED`, 8 compréhensions `INCOMPLETE` et 15 mappings
`CAPABILITY_NOT_CERTIFIED`. Le défaut déterministe avéré est que le validateur
exige `assertions[]` tout en ignorant les valeurs déjà présentes dans
`steps[].assertion`.

Le lot corrige ce point indépendamment du RAG :
`TestSpecificationAnalysisService.promoteStepAssertions` copie uniquement les
assertions d'étape non vides dans la liste globale lorsque cette liste est vide.
Il n'invente aucune donnée. Le test de non-régression le couvre. Les résultats
RAG doivent comparer ce correctif commun aux modes OFF et ON; il ne doit donc
pas être attribué au RAG.

## Architecture

```text
Demande ──► catalogue certifié du projet ──► BusinessKnowledgeRetrievalService
   │                  (RAG ON uniquement)                  │
   └──────────────────────────────────────────────────────► prompt Ollama
                                                           │
                                              compréhension indépendante Robot
                                                           │
                               validation métier ──► mapping déterministe certifié
```

`BusinessKnowledgeRetrievalService` est une frontière locale prévue pour être
remplaçable plus tard par une implémentation vectorielle/LangChain4j, sans
modifier le contrat métier. Ce lot n'ajoute ni dépendance, ni pgvector, ni table
ni migration.

## Sources, confiance et récupération

Seule source activée : le snapshot actif du catalogue Robot déjà chargé pour le
projet. Les connaissances retournées sont structurées : identifiant stable,
type (`CERTIFIED_KEYWORD` ou `CERTIFIED_ROUTE`), projet, version de
configuration, contenu, provenance `CERTIFIED_CATALOG`, score et confiance
`HIGH`.

La recherche hybride est déterministe : recouvrement lexical normalisé (accents
retirés) et correspondance exacte de routes/termes métier contrôlés. Le tri est
score décroissant puis identifiant. Projet et version doivent correspondre au
snapshot; sinon aucune connaissance n'est retournée. La limite et le budget de
caractères sont appliqués avant le prompt.

Les descriptions libres du catalogue, les scénarios générés/exécutés et les
rapports Robot ne sont pas utilisés. Ainsi une instruction stockée dans une
description ne peut pas devenir un prompt. Le contexte ne contient pas de
secret ni de donnée personnelle et il n'est jamais une preuve de certification.

## Contrats et sécurité

`BusinessKnowledgeRetrievalService.retrieve(projectId, catalogVersion, request,
limit)` retourne `List<BusinessKnowledge>`. Une variante interne reçoit un
snapshot afin d'éviter une seconde lecture pendant l'analyse.

`BusinessUnderstandingPromptBuilder.build(request, knowledge)` isole la demande
et les connaissances dans des balises différentes. Il rappelle que le contexte
est descriptif, non exécutable, et que les routes/mots-clés ne doivent pas être
émis. Le schéma JSON, la normalisation et toutes les validations existantes sont
conservés.

Le mapping reste exclusivement `BusinessToRobotMappingService`. La génération
reste impossible sans compréhension complète, assertions, arguments valides,
mapping certifié pour chaque étape et absence d'ambiguïté. Aucun candidat
Ollama ou document RAG ne peut devenir un mot-clé Robot.

## Activation et A/B

Par défaut : `BUSINESS_RAG_ENABLED=false`. Les propriétés sont :

```yaml
edupilot.business-rag.enabled: ${BUSINESS_RAG_ENABLED:false}
edupilot.business-rag.max-results: ${BUSINESS_RAG_MAX_RESULTS:6}
edupilot.business-rag.context-character-budget: ${BUSINESS_RAG_CONTEXT_CHARACTER_BUDGET:1800}
```

La réponse API conserve tous les champs existants et ajoute : `ragEnabled`,
`retrievedKnowledgeCount`, `retrievedKnowledgeIds` et `retrievalDurationMs`.
Le contenu des connaissances n'est pas retourné. Le script de qualité les
persiste dans des rapports séparés et accepte `-RagMode Off|On|Current`; il ne
lance aucun appel de lui-même sans `-ConfirmRun`.

## Tests ajoutés

- classement stable, isolation projet/version du snapshot et provenance;
- absence de connaissance, limite de résultats et budget;
- contenu de prompt limité aux données certifiées, sans instruction libre;
- promotion sans perte des assertions d'étape;
- RAG opt-in, métadonnées seules et compatibilité RAG OFF.

Les tests existants de mapping non certifié, arguments invalides, ambiguïtés et
contrat API restent applicables.

## Limites connues

Le catalogue V3 ne certifie toujours pas recherche, filtre, formulaire, fiche,
lecture d'attributs, export ni signature. Le RAG peut aider Ollama à produire
une compréhension structurée pour les capacités disponibles, mais ne peut pas
rendre ces actions générables. Le modèle `gemma2:2b` reste susceptible d'omettre
des champs : le RAG ne remplace pas la validation déterministe.

## Validation PowerShell 5.1

```powershell
Set-Location D:\dev\IA\EduPilot-project\EduPilot-ai
mvn test

Set-Location D:\dev\IA\EduPilot-project
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1
```

Pour A/B sur une instance isolée déjà démarrée, exécuter une campagne par mode
(ne pas exécuter ces commandes automatiquement) :

```powershell
# Démarrer/reconfigurer l'instance isolée selon sa procédure existante avec BUSINESS_RAG_ENABLED=false,
# puis lancer une campagne explicite :
$env:IT_EDUPILOT_ADMIN_TOKEN = '<jeton>'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -RagMode Off

# Même procédure isolée, BUSINESS_RAG_ENABLED=true, puis :
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -RagMode On
```

## Procédure de déploiement isolé proposée (non exécutée)

1. Exécuter les tests Maven et le préflight PowerShell.
2. Construire et démarrer uniquement selon la procédure validée d'`edupilot-it`,
   avec `BUSINESS_RAG_ENABLED=false` d'abord; ne pas toucher aux volumes,
   migrations, catalogue ou stack active.
3. Vérifier le contrat API et la campagne OFF.
4. Activer explicitement `BUSINESS_RAG_ENABLED=true` dans l'environnement
   isolé, répéter la campagne ON et comparer les rapports.
5. Ne promouvoir aucun changement si les cinq ambiguïtés critiques ne sont pas
   bloquées ou si un mot-clé non certifié est accepté.

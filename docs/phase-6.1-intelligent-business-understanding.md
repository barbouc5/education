# Phase 6.1 — Compréhension intelligente des demandes métier

## Architecture

L'endpoint `POST /api/test-projects/{projectId}/test-specifications/analyze`
réutilise `OllamaClient`, `ProjectRobotCatalogService` et le catalogue projet.
Il ne publie pas de suite, ne crée pas de scénario et ne lance pas Robot.

Le LLM reçoit la demande délimitée comme donnée et produit une proposition JSON.
`TestSpecificationAnalysisService` désérialise puis valide indépendamment :
intent, étapes, assertions, ambiguïtés, existence exacte des candidats dans le
catalogue, signatures et arité. La réponse expose les signatures réellement
chargées avec la version de configuration du catalogue. Une ambiguïté ou toute
erreur est bloquante et force `generationAllowed=false`.

Le contrat contient intent, preconditions, steps (action, data, assertion,
keywordCandidate), testData, assertions, ambiguities, assumptions et
keywordCandidates. Il ne contient pas de code Robot. Les mots-clés de sortie
sont enrichis depuis le catalogue réel ; aucun mot-clé libre n'est accepté.

## Réutilisation et limites

Le générateur existant continue de transformer directement une demande vers un
RobotPlan et une suite publiée. La nouvelle API est une étape d'analyse isolée
prévue pour devenir l'entrée du futur flux vérifié ; elle ne crée pas une
seconde architecture de catalogue, de prompt ou d'accès Ollama.

Les tests unitaires actuels simulent Ollama. Les évaluations réelles Ollama et
l'interface Angular de revue restent à réaliser avant une livraison complète.
Elles ne sont pas déclarées validées dans ce lot de code.

### Correction AI_RESPONSE_INVALID

`RestTemplateOllamaClient.generateJson` demande déjà à Ollama le format JSON
avec une température nulle. Le service d'analyse applique désormais une
normalisation limitée : seule une réponse JSON entièrement entourée d'une
balise Markdown est décapsulée. Aucune donnée métier n'est ajoutée ou déduite.
Le prompt impose explicitement l'objet et les types attendus, notamment les
huit propriétés et la structure de chaque étape.

En cas de JSON tronqué, de type incompatible ou de racine invalide, le backend
retourne toujours `AI_RESPONSE_INVALID`. Le journal ne contient pas la réponse
brute : uniquement sa taille, sa taille normalisée, son empreinte SHA-256 et,
si disponible, le chemin Jackson en erreur. Les propriétés manquantes restent
une réponse structurée avec des problèmes bloquants (`generationAllowed=false`)
et ne contournent jamais les contrôles du catalogue, des signatures ou des
ambiguïtés.

## Consolidation et déploiement

Le corpus de vingt demandes est documenté dans
`docs/phase-6.1-evaluation-corpus.md`. Les réponses simulées restent la source
de vérité des tests déterministes ; une évaluation Ollama réelle est séparée et
ne doit jamais transformer un résultat probabiliste en succès de build.

`integration/Test-BusinessUnderstandingLot.ps1` lance le test Java ciblé dans
une image Maven Java 21 avec montage Docker Desktop/Testcontainers. Son mode
par défaut est lecture seule et `-ConfirmRun` est explicite.

`integration/Deploy-BusinessUnderstanding-Isolated.ps1` prépare le seul
déploiement autorisé : il vérifie `desktop-linux` et les six conteneurs,
sauvegarde PostgreSQL, reconstruit uniquement `ai` avec `-ConfirmDeploy`, puis
contrôle l'API structurée et les historiques. Aucune migration n'est prévue.

Le contrôle HTTP utilise le contrat réel du contrôleur :
`POST /api/test-projects/{projectId}/test-specifications/analyze` avec un corps
`{"businessRequest":"..."}` et l'en-tête administrateur
`X-EduPilot-Admin-Token`. Les erreurs sont conservées dans le rapport local
avec leur catégorie (`TIMEOUT`, `NETWORK`, `HTTP`, `JSON` ou `VALIDATION`), le statut et
un extrait borné du corps ; le jeton n'est jamais écrit. Le mode
`-DiagnosticHttp` permet ce diagnostic sans build ni redémarrage. Il peut être
lancé sans jeton pour confirmer explicitement le `401`; les validations
fonctionnelles `-ConfirmDeploy` et `-PostDeployVerify` nécessitent le jeton dans
`IT_EDUPILOT_ADMIN_TOKEN`.

Après le déploiement déjà réalisé, utiliser uniquement :

```powershell
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -SelfTest
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -DiagnosticHttp
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -PostDeployVerify
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -PostDeployVerify -AiHttpTimeoutSeconds 60
```

Ces commandes sont compatibles Windows PowerShell 5.1, ne reconstruisent pas
l'image et ne redémarrent aucun service. `-AiHttpTimeoutSeconds` (60 par
défaut) borne chaque GET/POST IA ; `-AiTimeoutSeconds` (90 par défaut) borne
l'attente globale de disponibilité. Chaque analyse affiche son identifiant,
l'horodatage, le maximum autorisé, puis sa durée, son statut HTTP et PASS/FAIL.
Un échec IA reste inscrit au JSON et n'empêche pas les contrôles PostgreSQL ni
le manifeste des rapports Robot.

Angular 6.3 devra consommer `TestSpecificationResponse`, afficher intent,
étapes, questions/ambiguïtés, hypothèses et signatures candidates. Il devra
désactiver toute action de génération quand `generationAllowed` est faux et ne
jamais tenter de reconstruire un mot-clé localement. Aucun écran Angular n'est
ajouté en 6.1.

## Évaluation sémantique réelle

Le corpus versionné `integration/corpus/business-understanding-quality.json`
contient quinze demandes françaises couvrant élèves, cours, dashboard,
recherche, formulaires, cas négatifs, ambiguïtés, données manquantes et
fonctionnalités absentes du catalogue. Chaque cas décrit une référence
fonctionnelle (intention, assertions, données, ambiguïté critique et mots-clés
attendus) sans exiger une égalité textuelle.

`integration/Test-BusinessUnderstandingQuality.ps1` appelle séquentiellement
l'API d'analyse et produit un rapport JSON ainsi qu'un résumé Markdown. Le
score vérifie le contrat, la couverture sémantique de l'intention, les
assertions, les données, les ambiguïtés et la sécurité contre les placeholders
(`string`, `nom exact`, etc.) ou mots-clés inventés. HTTP 200 seul ne vaut
jamais succès. Le seuil GO est 85 %, zéro invention acceptée et 100 % des
ambiguïtés critiques détectées.

```powershell
.\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
.\integration\Test-BusinessUnderstandingQuality.ps1
.\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun
.\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -Repeats 2
.\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -TimeoutSeconds 60
```

Le mode réel exige `IT_EDUPILOT_ADMIN_TOKEN`, ne crée aucune donnée persistante
et ne doit être exécuté que depuis Windows sur `edupilot-it`. Aucun verdict GO
n'est déclaré avant l'exécution réelle du corpus. `-TimeoutSeconds` (60 par
défaut) borne chaque appel du corpus ; un timeout est classé séparément de HTTP,
JSON et réseau. Un rapport JSON est écrit après chaque cas et le rapport final
est donc disponible même lorsqu'un cas échoue ou expire.

Les réponses HTTP non-200 sont classées `HTTP` et reçoivent un score sémantique
nul. Une réponse 200 JSON structurée est classée `BUSINESS`, même lorsque
`generationAllowed=false`; un JSON illisible est classé `JSON`. Cette séparation
évite de compter les réponses 200 comme erreurs HTTP et empêche qu'un 502
obtienne des points de compréhension.

Le prompt Java rappelle désormais explicitement que `steps[].data` et
`ambiguities` sont des tableaux de chaînes et fournit un exemple de structure
vide valide, sans valeur métier fictive.

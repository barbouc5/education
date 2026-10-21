# Phase 6.2.3 — résilience des campagnes IA

`integration/Test-BusinessUnderstandingQuality.ps1` sépare maintenant les résultats métier des incidents techniques : `BUSINESS`, `TIMEOUT`, `NETWORK`, `HTTP`, `JSON`, `VALIDATION` et `RAG_MODE_MISMATCH`.

Une réponse HTTP 0 ou un délai dépassé produit systématiquement `ragModeObserved: "Unknown"`. Un mismatch RAG n'est produit que pour une réponse HTTP exploitable qui contient explicitement `ragEnabled` et dont la valeur diffère du mode demandé. Les incidents techniques ont un score de zéro.

Après un timeout, le rapport partiel est écrit avant un contrôle borné (cinq secondes) de l'API et, en mode RAG ON, d'Ollama. Aucun retry de génération n'est effectué. `/api/tags` ne sert qu'à indiquer `REACHABLE_NOT_PROVEN` : il ne prouve pas qu'un créneau de génération est utilisable. Par prudence, une campagne RAG ON s'arrête donc avec `ABORTED_TECHNICAL` si cette capacité ne peut pas être établie; les cas restants sont écrits en `NOT_RUN`.

Les rapports finaux et partiels portent un identifiant unique et sont remplacés atomiquement. Ils ne contiennent ni token, ni demande métier complète, ni réponse brute. Chaque cas inclut notamment `caseId`, les modes RAG demandé/observé, statut HTTP, catégorie, durée, horodatages et statut d'exécution. Le mode diagnostic ajoute seulement la longueur de la demande, la disponibilité des services et l'identifiant de corrélation éventuellement renvoyé.

Exemples Windows PowerShell 5.1 :

```powershell
.\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
.\integration\Compare-BusinessUnderstandingRag.ps1 -SelfTest

# Préflight ciblé, sans appel réseau
.\integration\Test-BusinessUnderstandingQuality.ps1 -CaseId data-course -RagMode On

# Diagnostic réel ciblé (à lancer seulement dans l'environnement autorisé)
.\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -RagMode On -CaseId data-course -Diagnostic -TimeoutSeconds 180
```

Le scénario `data-course` demande : « Consulter le cours de français et vérifier que son niveau et son enseignant sont renseignés. » Contrairement aux sept cas précédents, il combine la recherche d'une donnée de cours identifiée (`français`) et deux contrôles de propriétés (`niveau`, `enseignant`), plutôt qu'une navigation, un filtrage ou une validation de formulaire. Le corpus n'est pas modifié.

La validation réelle reste nécessaire sous Windows avec l'API EduPilot et Ollama : elle doit confirmer les chemins `/actuator/health`, la disponibilité réelle du moteur après timeout, et le comportement de bout en bout du diagnostic. Aucun réglage de modèle, de contexte, de prédiction ou de timeout Java n'est modifié par cette phase.

## Complément 6.2.4 — disponibilité et encodage

`serviceAvailability` sépare désormais l'API métier (`Api` et `BusinessEndpoint`) du contrôle indépendant (`HealthCheck`). Une requête métier HTTP 2xx observée par le diagnostic positionne `Api` et `BusinessEndpoint` à `AVAILABLE`, même si `/actuator/health` est absent ou retourne une erreur HTTP : dans ce cas `HealthCheck` est `HTTP_<code>` et ne constitue pas un faux diagnostic d'indisponibilité métier. Sans vérification, l'état reste `UNKNOWN`; seule une erreur de connexion du contrôle positionne l'API à `UNAVAILABLE`.

Après un timeout, `CanResume` n'est vrai que si le contrôle indépendant établit `Api=AVAILABLE` et si le mode RAG n'est pas `On`. En mode RAG ON, `/api/tags` peut seulement donner `REACHABLE_NOT_PROVEN`; la capacité de génération et l'absence de génération encore active restent `UNKNOWN`, donc la campagne s'arrête prudemment avec `ABORTED_TECHNICAL`.

Les rapports JSON et Markdown sont écrits en UTF-8 avec BOM via .NET, compatible Windows PowerShell 5.1. Les codes bloquants sont dédupliqués dans leur présentation de rapport uniquement : aucune décision du backend n'est modifiée.

## Complément 6.2.4 — contrat HTTP d'analyse

L'appel `POST /api/test-projects/{projectId}/test-specifications/analyze` construit maintenant explicitement son objet `{ "businessRequest": "…" }`, le sérialise avec `ConvertTo-Json`, puis transmet ses octets UTF-8 avec `Content-Type: application/json; charset=utf-8`. Le header `Accept: application/json` est envoyé et `X-EduPilot-Admin-Token` n'est ajouté que lorsqu'il est configuré. Le selftest valide la charge UTF-8, le type chaîne de `businessRequest`, l'absence de champ additionnel et les headers sans émettre de requête.

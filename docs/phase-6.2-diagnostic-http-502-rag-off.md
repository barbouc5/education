# EduPilot 6.2 — Diagnostic HTTP 502 en mode RAG OFF

## Cause racine établie

Le mode RAG OFF ne modifie pas le prompt : il ne récupère aucune connaissance et
appelle `BusinessUnderstandingPromptBuilder.build(request, List.of())`. Le
prompt contient le schéma JSON et la demande; sa taille est faible pour la
requête concernée. Il n'explique pas à lui seul une coupure reproductible à
environ 30 secondes.

Le chemin est : `TestSpecificationAnalysisService` → `OllamaClient.generateJson`
→ `RestTemplateOllamaClient.post` → `OllamaUnavailableException` →
`TestSpecificationExceptionHandler` → HTTP 502 `AI_SERVICE_UNAVAILABLE`.

`RestTemplateOllamaClient` reçoit le `RestTemplate` générique de `AppConfig`.
Il n'y a ni `setConnectTimeout`, ni `setReadTimeout`, ni valeur `30` dans le
client Ollama. Avec le `SimpleClientHttpRequestFactory` par défaut de
`RestTemplate`, les délais connexion/lecture ne sont pas explicitement fixés
par ce code (comportement du client HTTP/JVM). Les valeurs 3 s/15 s présentes
dans `application.yml` concernent exclusivement Robot Runner.

La limite observée ne vient donc pas d'une limite Java Ollama confirmée. Elle
est probablement imposée en dehors de ce code (Ollama, proxy/host Docker,
client HTTP sous-jacent ou interruption de transport). Le fait que `/api/tags`
réponde prouve la connectivité courte, pas qu'une génération `gemma2:2b` puisse
terminer dans ce délai.

## Catégorisation ajoutée

Le client distingue en interne, sans journaliser prompt, URL, corps, modèle ou
secret :

| Catégorie | Cause détectée |
|---|---|
| `TIMEOUT` | `SocketTimeoutException` dans la chaîne de causes |
| `CONNECTION` | `ConnectException` ou échec d'accès sans statut HTTP |
| `HTTP` | réponse HTTP non 2xx d'Ollama |
| `TRANSPORT` | autre `RestClientException` |
| `INVALID_RESPONSE` | réponse 2xx sans champ textuel `response`; reste une `MalformedOllamaResponseException` |

L'API reste volontairement générique (`AI_SERVICE_UNAVAILABLE` pour les quatre
premières catégories, `AI_RESPONSE_INVALID` pour le dernier) afin de ne pas
exposer des détails sensibles. Les logs internes ajoutent seulement catégorie
et type d'exception.

## Correction de délai proposée, non appliquée

Ne pas augmenter de délai avant d'avoir un diagnostic `TIMEOUT` réel. Si la
prochaine validation Windows confirme cette catégorie, le correctif minimal est
d'introduire un `RestTemplate` dédié à Ollama, avec :

```yaml
OLLAMA_CONNECT_TIMEOUT: 5s
OLLAMA_READ_TIMEOUT: 120s
```

Ces propriétés ne doivent pas réutiliser les délais Robot Runner. Elles seront
appliquées uniquement au client Ollama, documentées dans Compose et testées
pour vérifier le câblage, sans modifier RAG, catalogue, mapping ou données.

## Tests ajoutés

`RestTemplateOllamaClientTest` couvre maintenant : réponse JSON valide,
réponse invalide, transport générique, `SocketTimeoutException`,
`ConnectException` et erreur HTTP 502. Les tests vérifient les catégories, pas
les textes sensibles.

## Validation Windows proposée (non exécutée)

Après validation de ce correctif et déploiement isolé autorisé, faire une seule
requête valide et une ambiguë, puis relever le log `category=...`. Ne pas
relancer le corpus de 15 cas pour ce diagnostic. Si la catégorie est `TIMEOUT`,
appliquer ensuite le correctif configurable ci-dessus et répéter la même
requête unique.

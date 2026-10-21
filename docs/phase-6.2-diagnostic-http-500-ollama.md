# EduPilot 6.2 — Diagnostic ciblé HTTP 500 Ollama

## Conclusion

Pour `generateJson`, EduPilot envoie :

```json
{
  "model": "gemma2:2b",
  "prompt": "<prompt métier>",
  "stream": false,
  "format": "json",
  "options": { "temperature": 0 }
}
```

Il n'envoie pas `num_predict`, `num_ctx`, `top_p`, `seed` ni autre limite de
génération. Toutefois, le test Windows ultérieur a démontré une génération JSON
sans `num_predict` pendant 91,28 s : cette absence n'est donc pas une cause
établie du HTTP 500. La différence responsable reste à mesurer par le rejeu du
corps exact, documenté dans `phase-6.2-diagnostic-replay-ollama-request.md`.

Un HTTP 500 est renvoyé par Ollama lui-même : `RestTemplate` le classe `HTTP`,
le convertit en `OllamaUnavailableException`, puis le contrôleur expose le 502
générique `AI_SERVICE_UNAVAILABLE`. Ce 500 n'est pas une coupure du délai Java.
Le client EduPilot est un `RestTemplate` générique sans timeout explicite; il
n'existe pas de valeur 30 s dans ce chemin. Les délais Robot Runner ne lui sont
pas applicables. Les intermédiaires visibles sont uniquement le pont Docker
`host.docker.internal` et le client HTTP Java; aucun proxy applicatif EduPilot
ne se trouve entre AI et Ollama.

Le 500 peut venir du moteur Ollama (erreur interne, mémoire/contexte ou
génération JSON) ou d'une interruption interne pendant la génération. Les
données disponibles ne permettent pas de trancher davantage sans reproduire le
corps technique exact et consulter le journal Ollama au même horodatage.

## Instrumentation sûre ajoutée

`RestTemplateOllamaClient` journalise désormais, sans prompt, réponse, URL,
modèle ni secret :

- succès : `durationMs` et type `json`/`text`;
- échec de transport : `durationMs`, catégorie et classe d'exception;
- réponse invalide : `durationMs` seulement.

Les catégories sont `TIMEOUT`, `CONNECTION`, `HTTP`, `TRANSPORT` et, pour une
réponse 2xx non conforme, `INVALID_RESPONSE` via l'exception de contrat.
L'API publique reste volontairement générique.

## Reproduction contrôlée Windows — ne pas exécuter sans validation

Utiliser une requête courte non sensible. Le premier appel reproduit les
paramètres EduPilot; le second isole uniquement la borne de sortie utilisée par
le test direct. Aucun corpus n'est lancé.

```powershell
$ollama = 'http://127.0.0.1:11434/api/generate'
$prompt = 'Réponds uniquement avec ce JSON : {"intent":"vérifier","preconditions":[],"steps":[],"testData":[],"assertions":[],"ambiguities":[],"clarificationQuestions":[],"assumptions":[],"missingInformation":[]}'

# Équivalent technique EduPilot : stream=false, format=json, temperature=0,
# sans num_predict ni num_ctx.
$eduPilotBody = @{ model='gemma2:2b'; prompt=$prompt; stream=$false; format='json'; options=@{ temperature=0 } } | ConvertTo-Json -Depth 5 -Compress
Measure-Command { Invoke-WebRequest -UseBasicParsing -Method Post -Uri $ollama -ContentType 'application/json' -Body $eduPilotBody -TimeoutSec 180 }

# Contrôle : même corps, seulement la limite qui avait réussi dans le test Windows.
$boundedBody = @{ model='gemma2:2b'; prompt=$prompt; stream=$false; format='json'; options=@{ temperature=0; num_predict=250 } } | ConvertTo-Json -Depth 5 -Compress
Measure-Command { Invoke-WebRequest -UseBasicParsing -Method Post -Uri $ollama -ContentType 'application/json' -Body $boundedBody -TimeoutSec 180 }
```

Pour valider le chemin réseau du conteneur, exécuter la même requête depuis
`edupilot-it-ai-1` uniquement si son image possède un client HTTP approprié;
sinon utiliser un conteneur de diagnostic éphémère sur le réseau isolé, sans
volume et sans modifier les six services. Relever ensuite la ligne
`Ollama request ... durationMs=... category=...` et les logs Ollama du même
instant, sans copier de prompt ni de réponse dans un rapport.

## Correction minimale proposée, non appliquée

Ne pas changer modèle, `num_predict`, `num_ctx` ou température sans validation.
Si le rejeu du corps exact échoue également, investiguer Ollama/ressources
plutôt que le pipeline EduPilot. S'il réussit alors que l'API échoue, comparer
empreinte, longueur, concurrence et transport. Si `TIMEOUT` apparaît, examiner
séparément les délais configurables sans toucher aux paramètres de génération.

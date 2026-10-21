# EduPilot 6.2 — Reproduction contrôlée d'une requête Ollama HTTP 500

## Conclusion à ce stade

La preuve fournie le 19 octobre 2026 élimine une hypothèse : l'absence de
`num_predict` n'explique pas, à elle seule, l'échec. Ollama a généré une
réponse JSON de 804 tokens en 91,28 s avec `stream=false`, `format=json` et
`temperature=0`, sans cette limite explicite. Aucun correctif de paramètre de
génération n'est donc justifié à ce stade.

Le client EduPilot construit pour l'analyse métier le corps suivant :

```json
{"model":"<OLLAMA_MODEL>","prompt":"<prompt construit>","stream":false,"format":"json","options":{"temperature":0}}
```

Il ne transmet ni `num_predict`, ni `num_ctx`, ni `top_p`, ni `seed`.
`BusinessUnderstandingPromptBuilder` compose le prompt JSON à partir de la
demande, des consignes de sortie et, si activées, de connaissances filtrées. Il
est ensuite passé tel quel à `RestTemplateOllamaClient.generateJson`.

Un `RestTemplate` standard est utilisé par `AppConfig` : aucun timeout de 30 s
n'est configuré dans ce chemin. Docker Compose configure seulement le pont
`host.docker.internal:11434`; aucun proxy EduPilot intermédiaire n'est défini.
Un HTTP 500 reçu est donc catégorisé `HTTP`, converti en
`OllamaUnavailableException`, puis volontairement exposé comme 502 générique
`AI_SERVICE_UNAVAILABLE`, sans corps Ollama. Cela localise l'échec côté Ollama
ou sur son chemin d'exécution, mais n'en établit pas encore la cause.

## Instrumentation opt-in

`OLLAMA_DIAGNOSTIC_CAPTURE_FILE` est vide par défaut. S'il désigne un fichier
local contrôlé, le client sérialise le même `Map` Java que celui donné à
`RestTemplate`, avant l'appel HTTP, dans ce fichier. Il journalise uniquement :

- longueur en octets et SHA-256 de la requête ;
- durée et catégorie (`TIMEOUT`, `CONNECTION`, `HTTP`, `TRANSPORT`) ;
- classe d'exception.

Il ne journalise ni prompt, ni sortie Ollama, ni URL, ni modèle, ni secret. La
capture est un JSON sémantiquement identique au corps envoyé par le convertisseur
JSON Spring; elle est destinée au rejeu UTF-8 contrôlé, pas à une comparaison de
la mise en forme des octets du convertisseur HTTP. Une erreur d'écriture ne
modifie jamais le comportement de génération.

La variable est explicitement transmise dans `docker-compose.integration.yml` :
une variable PowerShell hôte ne suffit donc pas sans cette substitution Compose.
Cette modification ne déploie ni ne recrée aucun service.

## Procédure Windows PowerShell 5.1 (à exécuter uniquement après validation)

Ne réaliser qu'une demande métier approuvée, hors corpus, en série et sans autre
génération Ollama. Définir temporairement dans l'environnement utilisé par
Compose :

```powershell
$env:IT_OLLAMA_DIAGNOSTIC_CAPTURE_FILE = '/tmp/edupilot-ollama-replay.json'
```

Appliquer ensuite le mécanisme isolé existant pour reconstruire/recréer **le
service `ai` seulement**, jamais PostgreSQL, Robot Runner ou Angular. Cette
documentation ne déclenche aucun déploiement. Vérifier dans les logs AI la
longueur et l'empreinte, pas le contenu.

Après l'unique appel approuvé, copier le fichier sans l'afficher vers un chemin
temporaire local protégé, puis choisir **un** des deux modes ci-dessous. Le
script le supprime en `finally`, même après une erreur :

```powershell
$localCapture = Join-Path $env:TEMP 'edupilot-ollama-replay.json'
docker cp edupilot-it-ai-1:/tmp/edupilot-ollama-replay.json $localCapture

.\integration\Replay-OllamaBusinessRequest.ps1 -ConfirmRun `
  -ReplayFile $localCapture `
  -OllamaUrl 'http://127.0.0.1:11434/api/generate' `
  -TimeoutSeconds 180
```

Pour comparer aussi le chemin API, recopier d'abord une nouvelle capture, puis
créer manuellement un fichier temporaire
UTF-8 contenant seulement la même demande métier, puis fournir les paramètres
ci-dessous. La sortie ne contient que statuts, durées, tailles de réponse et
SHA-256 de la requête rejouée ; elle n'affiche aucune donnée métier ni token.

```powershell
.\integration\Replay-OllamaBusinessRequest.ps1 -ConfirmRun `
  -ReplayFile $localCapture `
  -ApiBaseUrl 'http://127.0.0.1:18082' `
  -ProjectId '00000000-0000-0000-0000-000000000001' `
  -BusinessRequestFile $businessRequestFile `
  -AdminToken $env:IT_EDUPILOT_ADMIN_TOKEN `
  -TimeoutSeconds 180
```

Ne pas fournir `-ApiBaseUrl` pour le seul rejeu direct. Le second mode envoie
une requête API et est donc explicitement opt-in. Ses empreintes et longueurs
correspondent à l'enveloppe API ; elles ne doivent pas être confondues avec
l'empreinte de la requête Ollama capturée. Supprimer également la capture
restée dans le conteneur dès l'analyse terminée et vider
`IT_OLLAMA_DIAGNOSTIC_CAPTURE_FILE` avant tout retour au fonctionnement normal.

Validation sans réseau :

```powershell
.\integration\Replay-OllamaBusinessRequest.ps1 -SelfTest
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -SelfTest
```

## Cycle unique Windows PowerShell 5.1 — après validation uniquement

Cette procédure ne doit être exécutée qu'une fois, avec une demande métier
approuvée hors corpus. Elle ne lance aucun appel automatiquement : le seul appel
vers Ollama est l'appel API explicitement identifié à l'étape 3, puis son unique
rejeu direct à l'étape 5. Le mode `CaptureOnly` évite volontairement les deux
appels de contrôle normalement effectués par `ConfirmDeploy`.

Ouvrir PowerShell 5.1 à la racine du dépôt, puis préparer un dossier local
temporaire à ACL restrictive. Ne pas utiliser un volume Docker ni un dossier du
dépôt pour la capture.

```powershell
$captureInContainer = '/tmp/edupilot-ollama-replay.json'
$diagnosticRoot = Join-Path $env:LOCALAPPDATA ('EduPilot\ollama-diagnostic-' + [guid]::NewGuid().ToString('N'))
$localCapture = Join-Path $diagnosticRoot 'request.json'
New-Item -ItemType Directory -Path $diagnosticRoot -Force | Out-Null
& icacls $diagnosticRoot /inheritance:r /grant:r "${env:USERNAME}:(OI)(CI)F" /grant:r '*S-1-5-18:(OI)(CI)F' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Impossible de protéger le dossier de diagnostic.' }

.\integration\Replay-OllamaBusinessRequest.ps1 -SelfTest
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -SelfTest
```

1. Recréer uniquement `edupilot-it-ai-1` avec la capture active. La commande
   conserve les six contrôles d'identité, Flyway V1–V8, sauvegarde PostgreSQL,
   comptages historiques et empreintes Robot. Elle ne recrée ni PostgreSQL, ni
   Robot Runner, ni applications Angular.

```powershell
.\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -ConfirmDeploy -CaptureOnly `
  -DiagnosticCaptureFile $captureInContainer
```

`PASS - AI diagnostic capture environment` est obligatoire. Cette première
commande peut reconstruire l'image AI si nécessaire; ne lui ajouter
`-SkipAiBuild` que si l'image validée contient déjà l'instrumentation.

2. Vérifier le mode réellement présent dans le conteneur, sans afficher le
   contenu capturé :

```powershell
docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' edupilot-it-ai-1 |
  Select-String '^OLLAMA_DIAGNOSTIC_CAPTURE_FILE=/tmp/edupilot-ollama-replay.json$'
```

3. Envoyer **une seule** demande métier approuvée à l'API. Utiliser la console,
   Postman ou la commande déjà approuvée par l'équipe; ne lancer ni corpus ni
   `Test-BusinessUnderstandingQuality.ps1`. Relever uniquement l'horodatage,
   le code HTTP et la ligne de log AI contenant `requestLength` et `sha256`.

4. Récupérer la capture sans jamais l'afficher et vérifier que son empreinte est
   celle relevée dans les logs. Une divergence est `FAIL` : ne pas rejouer.

```powershell
docker cp "edupilot-it-ai-1:$captureInContainer" $localCapture
if (-not (Test-Path -LiteralPath $localCapture -PathType Leaf)) { throw 'FAIL: capture absente.' }
$captureHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $localCapture).Hash.ToLowerInvariant()
$captureLength = (Get-Item -LiteralPath $localCapture).Length
[pscustomobject]@{ CaptureLength = $captureLength; CaptureSha256 = $captureHash } | Format-List
```

5. Rejouer directement les mêmes octets UTF-8. Le script lit le fichier sous
   forme de `byte[]`, calcule l'empreinte avant l'envoi, puis publie l'empreinte
   des octets effectivement donnés à `HttpWebRequest`. Les deux indicateurs
   `ReplayBodyMatchesCaptured...` doivent être `true`.

```powershell
.\integration\Replay-OllamaBusinessRequest.ps1 -ConfirmRun `
  -ReplayFile $localCapture `
  -OllamaUrl 'http://127.0.0.1:11434/api/generate' `
  -TimeoutSeconds 180
```

6. Nettoyer même si le rejeu échoue, puis recréer seulement AI avec la capture
   désactivée. Exécuter ce bloc immédiatement après l'étape 4 ou 5 :

```powershell
try {
  docker exec edupilot-it-ai-1 sh -c 'rm -f -- /tmp/edupilot-ollama-replay.json'
} finally {
  if (Test-Path -LiteralPath $localCapture) { Remove-Item -LiteralPath $localCapture -Force }
  $env:IT_OLLAMA_DIAGNOSTIC_CAPTURE_FILE = ''
  # A child process keeps this finally block active even if the deploy script exits non-zero.
  & powershell.exe -NoProfile -File .\integration\Deploy-BusinessUnderstanding-Isolated.ps1 `
    -ConfirmDeploy -DisableDiagnosticCapture -SkipAiBuild
  if (Test-Path -LiteralPath $diagnosticRoot) { Remove-Item -LiteralPath $diagnosticRoot -Force }
}
```

`PASS - AI diagnostic capture disabled` est obligatoire. La commande de
désactivation réalise aussi les vérifications de conservation avant/après, sans
appel Ollama automatique. Le fichier est supprimé du conteneur et de Windows,
même si le rejeu ou `docker cp` échoue (dans ce dernier cas, lancer l'étape 6
immédiatement).

## Critères PASS / FAIL

- **PASS préparation :** les deux `-SelfTest` passent; les six identités,
  PostgreSQL, Flyway V1–V8, sauvegarde, comptages et empreintes Robot sont
  `PASS` lors des deux recréations AI.
- **PASS intégrité :** empreinte et taille copiées concordent avec le log AI;
  `ReplayBodyMatchesCapturedSha256=true` et
  `ReplayBodyMatchesCapturedLength=true`.
- **PASS nettoyage :** `AI diagnostic capture disabled` est `PASS`, le fichier
  local et `/tmp/edupilot-ollama-replay.json` sont absents.
- **FAIL :** capture absente, empreinte divergente, toute identité différente,
  Flyway hors V1–V8, variation de comptage/empreinte Robot ou capture encore
  active. Ne pas relancer et conserver uniquement les rapports non sensibles.

## Interprétation

| Observation | Conclusion suivante |
|---|---|
| Rejeu direct retourne le même HTTP 500 | Le corps métier exact suffit à reproduire : inspecter les logs Ollama corrélés et les ressources/modèle. |
| Rejeu direct réussit, API échoue | Comparer empreinte/longueur capturées, concurrence Ollama et transport conteneur-hôte. |
| Les deux réussissent isolément | Rechercher concurrence, pression mémoire ou interruption au moment de l'échec initial. |
| Une catégorie `TIMEOUT` apparaît | Examiner séparément les délais du client ; ce n'est pas un HTTP 500 émis par Ollama. |

Les tests unitaires vérifient la forme capturée (format, options et absence des
limites non envoyées) ainsi que le caractère non bloquant d'une erreur de
capture. Ils ne contactent ni Ollama ni Docker.

# Phase 6.2.6 — comparaison de requêtes Ollama réelles

Le diagnostic 6.2.5 démontre que des prompts courts et une séquence représentative simplifiée sont stables. Il ne reproduit pas le prompt construit par EduPilot, ni le contexte RAG. La phase 6.2.6 compare donc les deux corps `generateJson` réellement capturés par le mécanisme Java existant : une capture RAG OFF et une capture RAG ON du même cas métier, idéalement `data-course`.

`Compare-OllamaCapturedRequests.ps1` ne construit pas de requête Ollama. Il lit les captures exactes, en extrait localement des métadonnées anonymisées (modèle, `stream`, `format`, `temperature`, longueur/empreinte du prompt), puis appelle séquentiellement `Replay-OllamaBusinessRequest.ps1` pour rejouer les octets exacts. Le replay existant supprime chaque capture après usage. Il n'y a aucun retry ni parallélisme.

## Préparation sans réseau

```powershell
.\integration\Replay-OllamaBusinessRequest.ps1 -SelfTest
.\integration\Compare-OllamaCapturedRequests.ps1 -SelfTest
```

## Expérience réelle, uniquement après validation

Produire une capture OFF et une capture ON par le mécanisme opt-in documenté dans `phase-6.2-diagnostic-replay-ollama-request.md`, pour le même cas, chacune dans un répertoire temporaire protégé. Ne pas afficher leurs contenus. Vérifier avant de continuer que les appels API correspondants sont seuls et que les captures appartiennent à `gemma2:2b`.

```powershell
.\integration\Compare-OllamaCapturedRequests.ps1 -ConfirmRun `
  -RagOffCapture $ragOffCapture `
  -RagOnCapture $ragOnCapture `
  -OllamaUrl 'http://127.0.0.1:11434/api/generate' `
  -TimeoutSeconds 180
```

Le rapport UTF-8 contient seulement les empreintes SHA-256, tailles, paramètres de génération, durées, statuts HTTP, tailles de réponse et catégories `SUCCESS`, `TIMEOUT`, `HTTP` ou `NETWORK`. Il ne contient aucun prompt, aucune réponse, token ni secret. Les captures sont détruites par le replay existant ; si l'outil s'arrête avant leur rejeu, les supprimer manuellement dans le répertoire temporaire protégé.

## Interprétation

- OFF et ON réussissent : le blocage est intermittent ou dépend de la séquence/charge, pas du seul contenu capturé.
- OFF réussit mais ON timeout : la différence de taille/empreinte du prompt RAG est une piste prioritaire ; conserver les métadonnées et corréler avec les logs Ollama.
- Les deux timeout : investiguer l'état du moteur/processus et les logs Ollama avant tout changement de paramètre.
- HTTP/JSON : ce n'est pas un timeout de génération ; diagnostiquer séparément le statut et la réponse locale, sans l’ajouter au rapport.

Aucun paramètre de production, client Java, stack ou données persistantes n'est modifié par ces scripts.

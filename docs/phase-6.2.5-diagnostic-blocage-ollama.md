# Phase 6.2.5 — diagnostic de blocage Ollama

## Constats disponibles

Le blocage observé n'est pas expliqué par le scénario `data-course` seul : ce scénario a déjà réussi isolément. Les sept générations précédentes ont terminé entre 17 et 27 secondes, alors que la huitième ne possède pas de log de fin et que `ollama ps` reste à `Stopping...`. Cela situe le phénomène dans l'état du moteur après une séquence, sans établir sa cause racine.

L'inspection de `RestTemplateOllamaClient` montre : `stream:false`, `format:"json"` et `temperature:0` pour les générations JSON. Le client n'envoie ni `keep_alive`, ni `num_ctx`, ni `num_predict`. Le `RestTemplate` injecté est créé sans timeout explicitement configuré pour Ollama. Ces constats sont des hypothèses de travail, pas une autorisation de changer la production.

## Outil de reproduction sûr

`integration/Diagnose-OllamaSequentialGeneration.ps1` appelle directement l'API Ollama, séquentiellement et sans aucun retry. Il ne transmet ni token EduPilot ni prompt métier complet aux rapports. Après chaque appel, il recueille seulement la joignabilité de `/api/tags`, les modèles annoncés et les métadonnées locales de processus. `/api/tags` est explicitement marqué `generationReadiness: UNKNOWN` : il ne prouve pas qu'une génération est possible.

Deux expériences sont disponibles :

```powershell
# Sans réseau
.\integration\Diagnose-OllamaSequentialGeneration.ps1 -SelfTest

# Même demande minimale, séquentiellement
.\integration\Diagnose-OllamaSequentialGeneration.ps1 `
  -ConfirmRun -Experiment MinimalRepeat -RepeatCount 8 -TimeoutSeconds 180

# Séquence représentative, data-course en dernier
.\integration\Diagnose-OllamaSequentialGeneration.ps1 `
  -ConfirmRun -Experiment RepresentativeSequence -TimeoutSeconds 180
```

Au premier timeout, HTTP non-2xx, JSON invalide ou incident réseau, le script écrit son rapport UTF-8 puis s'arrête. Il ne tue aucun processus et ne soumet pas de nouvelle génération après l'incident. Les rapports contiennent identifiants de cas, tailles, durées, statuts HTTP, catégories, modèle, processus et disponibilité ; jamais le prompt ni la réponse.

## Recommandations selon les preuves

1. Prouvé : reproduire d'abord les deux expériences et comparer l'index de l'échec, la durée et l'état du processus.
2. À confirmer : si l'échec n'existe qu'après plusieurs appels, collecter les logs Ollama/Java horodatés et le rapport, sans modifier de paramètre.
3. Non démontré : augmenter les timeouts, modifier `keep_alive`, `num_ctx`, `num_predict`, le modèle ou tuer le serveur. Ces actions demandent une validation explicite après diagnostic.

# EduPilot 6.2 — Validation isolée RAG A/B

## Garantie de configuration

Une variable PowerShell hôte n'est pas automatiquement présente dans un
conteneur. `docker-compose.integration.yml` mappe maintenant explicitement
`IT_BUSINESS_RAG_ENABLED` vers `BUSINESS_RAG_ENABLED` du seul service `ai`.
Le script de déploiement vérifie ensuite deux preuves indépendantes :

1. `docker inspect` confirme la variable réellement présente dans
   `edupilot-it-ai-1`;
2. la réponse de l'API confirme `ragEnabled` pour une analyse réelle.

Les deux doivent correspondre au mode demandé. Aucune valeur de secret n'est
affichée.

## Scripts

- `Deploy-BusinessUnderstanding-Isolated.ps1` accepte `-RagMode Off|On` avec
  `-ConfirmDeploy`. Il exécute uniquement
  `docker compose ... up -d --no-deps --force-recreate ai`; PostgreSQL, Robot
  Runner, API, test-web et web ne sont ni recréés ni démarrés.
- Le premier passage peut construire l'image AI. Le second utilise
  `-SkipAiBuild`, donc les deux modes utilisent exactement la même image.
- `Test-BusinessUnderstandingQuality.ps1` exige `-ConfirmRun` pour appeler
  Ollama, vérifie le `ragEnabled` observé avec `-RagMode`, et nomme les rapports
  par mode.
- `Compare-BusinessUnderstandingRag.ps1` ne fait aucun appel HTTP/Ollama; il
  produit le comparatif à partir de deux rapports existants.

Les contrôles conservés avant/après chaque recréation couvrent contexte
`desktop-linux`, identité des six conteneurs, santé PostgreSQL, Flyway V1–V8,
sauvegarde `pg_dump`, comptages historiques et empreintes des rapports Robot.

## Tests de scripts sans Docker ni Ollama

```powershell
Set-Location D:\dev\IA\EduPilot-project
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -SelfTest
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Compare-BusinessUnderstandingRag.ps1 -SelfTest
```

## Commandes de validation proposées — ne pas exécuter sans validation

```powershell
Set-Location D:\dev\IA\EduPilot-project
$env:IT_EDUPILOT_ADMIN_TOKEN = '<jeton-it>'

# Une seule construction de l'image 6.2 et recréation du seul service AI.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -ConfirmDeploy -RagMode Off

# Campagne OFF : 15 appels seulement, explicitement autorisés.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -RagMode Off

# Même image; seule la configuration et le conteneur AI changent.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Deploy-BusinessUnderstanding-Isolated.ps1 -ConfirmDeploy -SkipAiBuild -RagMode On

# Campagne ON : 15 appels seulement, explicitement autorisés.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Test-BusinessUnderstandingQuality.ps1 -ConfirmRun -RagMode On

# Remplacer les chemins par les deux rapports créés ci-dessus; aucune requête réseau.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\integration\Compare-BusinessUnderstandingRag.ps1 -OffReport .\integration\reports\business-understanding-quality-rag-off-<stamp>.json -OnReport .\integration\reports\business-understanding-quality-rag-on-<stamp>.json
```

Les rapports distincts contiennent scores, compréhensions complètes, mappings
complets, blocages justifiés/injustifiés, ambiguïtés, inventions, codes,
connaissances utilisées et latences. Le comparatif calcule les écarts principaux.

## Warning de persistance de certification

`Robot certification persistence failed` est attendu lors du test négatif
`RobotCatalogCertificationServiceTest.preservesPersistenceFailureCodeForUnexpectedJdbcErrors` : le dépôt simule une erreur JDBC et le service doit retourner
`CERTIFICATION_PERSISTENCE_FAILED`. Ce warning ne contourne ni n'affaiblit la
certification; il démontre que l'échec est typé et bloquant.

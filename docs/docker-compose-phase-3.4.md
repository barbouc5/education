# Phase 3.4 — environnement Docker Compose

Le profil par défaut démarre les six services `postgres`, `api`, `ai`, `web`,
`test-web` et `robot-runner`. PgAdmin reste disponible uniquement avec le
profil optionnel `tools`.

## Prérequis Windows

- Docker Desktop configuré pour les conteneurs Linux ;
- partage du lecteur `D:` autorisé dans Docker Desktop ;
- Ollama accessible depuis Docker Desktop et modèle configuré disponible ;
- ports 4200, 4300, 5432, 8080, 8082 et 8090 libres.

Le Runner accède au daemon Docker Desktop via `/var/run/docker.sock`. Ce montage
donne au service Runner des privilèges équivalents à ceux du daemon et doit
rester réservé au poste de développement. Le socket n'est jamais monté dans les
conteneurs Robot temporaires.

Les chemins Windows du projet ne sont pas transmis aux conteneurs Robot. Trois
volumes Docker nommés sont utilisés afin que le daemon et les conteneurs frères
voient les mêmes données :

- `edupilot-robot-suites` : suites publiées par EduPilot-ai et lues par le Runner ;
- `edupilot-robot-resources` : `common.robot` et ressources partagées ;
- `edupilot-robot-results` : `report.html`, `log.html` et `output.xml`.

Au démarrage, le Runner copie uniquement les suites et ressources absentes du
répertoire hôte vers les volumes. Il n'écrase donc pas les suites déjà publiées.
Le volume PostgreSQL `postgres_data` reste inchangé.

## Préparation de l'environnement

Depuis `D:\dev\IA\EduPilot-project` :

```powershell
Set-Location 'D:\dev\IA\EduPilot-project'

if (-not (Test-Path '.env')) {
    Copy-Item '.env.example' '.env'
}

$runnerToken = [Convert]::ToBase64String(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(48)
)

$envContent = (Get-Content -Raw '.env') `
    -replace '(?m)^ROBOT_RUNNER_TOKEN=.*$', "ROBOT_RUNNER_TOKEN=$runnerToken"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[IO.File]::WriteAllText((Resolve-Path '.env'), $envContent, $utf8NoBom)

# Renseigner dans .env les mots de passe PostgreSQL/PgAdmin.
notepad '.env'
```

Le fichier `.env` ne doit jamais être commité.

## Construction et démarrage

L'image `edupilot-robot-framework` est l'image d'exécution éphémère utilisée par
le Runner. Elle est distincte du service Spring Boot `robot-runner`.

```powershell
Set-Location 'D:\dev\IA\EduPilot-project'

docker build `
    --pull `
    --tag edupilot-robot-framework:18.9.1 `
    --file '.\EduPilot-web\e2e\Dockerfile.robot' `
    '.\EduPilot-web\e2e'

docker compose config --quiet
docker compose build --pull
docker compose up -d
docker compose ps
```

Ne pas utiliser `docker compose down -v` : cette commande supprimerait les
volumes et les données persistantes. Pour arrêter sans supprimer les volumes :

```powershell
docker compose stop
```

Pour redémarrer après une modification de sources :

```powershell
docker compose build
docker compose up -d
```

## Contrôles

```powershell
Invoke-WebRequest 'http://localhost:4200/eleves' -UseBasicParsing
Invoke-WebRequest 'http://localhost:4300/scenarios' -UseBasicParsing
Invoke-WebRequest 'http://localhost:8080/api/eleves' -UseBasicParsing
Invoke-WebRequest 'http://localhost:8082/v3/api-docs' -UseBasicParsing
Test-NetConnection localhost -Port 8090

docker compose logs --tail 100 postgres api ai web test-web robot-runner
docker volume ls --filter 'name=edupilot-robot'
```

## Validation fonctionnelle à exécuter

Ouvrir `http://localhost:4300/scenarios`.

Scénario positif :

> Ouvrir la page des élèves, vérifier le shell EduPilot puis vérifier que le
> titre « Suivi individuel premium » est affiché.

Le résultat attendu est `PASSED`, puis l'ouverture de `report.html` et
`log.html`, ainsi que le téléchargement de `output.xml`.

Scénario négatif :

> Ouvrir la page des élèves puis vérifier que le titre « PAGE VOLONTAIREMENT
> INTROUVABLE » est affiché.

Le résultat attendu est `FAILED` (échec d'assertion), pas `ERROR` ou
`TIMED_OUT`. Les trois rapports doivent rester consultables. Ces résultats ne
doivent être déclarés validés qu'après une exécution réelle dans le navigateur.

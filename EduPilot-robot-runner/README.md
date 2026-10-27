# EduPilot Robot Runner

Service Spring Boot autonome qui lance une suite Robot Framework autorisée dans
un conteneur temporaire basé sur `edupilot-robot-runner:18.9.1`. Le service ne
génère pas de test et n'accepte ni commande Docker, ni image, ni chemin libre de
la part du client.

## Prérequis

- Java 21 et Maven 3.9 ou plus récent ;
- Docker Desktop démarré et la commande `docker` accessible au processus Java ;
- image locale `edupilot-robot-runner:18.9.1` déjà construite ;
- Angular accessible depuis les conteneurs à l'URL configurée, par défaut
  `http://host.docker.internal:4200` ;
- arborescence `EduPilot-web/e2e/tests` et `EduPilot-web/e2e/resources` ;
- jeton partagé long et aléatoire, transmis hors du dépôt Git.

Le Runner orchestre Docker et doit être réservé à une machine de confiance. Il
ne monte jamais le socket Docker dans le conteneur Robot, mais le processus Java
qui lance la CLI Docker dispose nécessairement des droits Docker de son compte.

## Compilation et tests

Depuis `EduPilot-robot-runner` :

```powershell
mvn test
mvn package
```

Les tests utilisent une abstraction de l'exécuteur et ne nécessitent pas Docker.

## Configuration

| Variable | Valeur par défaut | Rôle |
|---|---|---|
| `ROBOT_RUNNER_TOKEN` | aucune | Jeton obligatoire de l'en-tête `X-Runner-Token` |
| `ROBOT_RUNNER_BIND_ADDRESS` | `127.0.0.1` | Adresse d'écoute |
| `ROBOT_RUNNER_PORT` | `8090` | Port HTTP |
| `ROBOT_RUNNER_IMAGE` | `edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f` | Image Robot autorisée, épinglée par digest |
| `ROBOT_RUNNER_IMAGE_DIGEST` | `sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f` | Digest V4 signé dans l'attestation et exigé à l'exécution |
| `ROBOT_E2E_DIRECTORY` | `../EduPilot-web/e2e` | Racine contenant `tests` et `resources` |
| `ROBOT_RESULTS_DIRECTORY` | `./robot-results` | Racine des résultats par identifiant |
| `ROBOT_SUITES_VOLUME` | vide | Volume Docker nommé des suites en mode Compose |
| `ROBOT_RESOURCES_VOLUME` | vide | Volume Docker nommé des ressources en mode Compose |
| `ROBOT_RESULTS_VOLUME` | vide | Volume Docker nommé des rapports en mode Compose |
| `ROBOT_DOCKER_NETWORK` | `bridge` | Réseau attribué aux conteneurs Robot temporaires |
| `ROBOT_BASE_URL` | `http://host.docker.internal:4200` | URL Angular vue depuis le conteneur Robot |
| `ROBOT_BROWSER` | `chromium` | Navigateur Browser Library : `chromium`, `firefox` ou `webkit` |
| `ROBOT_HEADLESS` | `true` | Exécution du navigateur sans interface graphique |
| `ROBOT_TIMEOUT` | `5m` | Durée maximale d'une exécution |
| `ROBOT_MAX_CONCURRENT_EXECUTIONS` | `2` | Nombre maximal d'exécutions simultanées |
| `ROBOT_MAX_LOG_BYTES` | `262144` | Plafond des sorties Docker lues en mémoire |

## Système de fichiers et déploiement

L'image runtime utilise Eclipse Temurin 21 sur Ubuntu/glibc. Au démarrage, le Runner
vérifie que les racines montées `/robot/e2e/tests` et `/robot/e2e/resources`
fournissent `SecureDirectoryStream`; il refuse de démarrer si cette capacité est
absente ou si les racines ne sont pas accessibles. La capture continue d'utiliser
des ouvertures relatives sans suivi des liens, les empreintes SHA-256 et les
contrôles de changement de fichier.

Docker Compose conserve les volumes nommés et le socket Docker requis par le Runner.
Le changement de base ne rend pas ce montage rootless. En Kubernetes/OpenShift, le
volume doit être lisible et compatible avec `SecureDirectoryStream`; les permissions
du PVC et du secret de signature doivent aussi correspondre à l'UID/GID du pod. Un
déploiement OpenShift avec SCC restreint ne peut pas utiliser le socket Docker hôte
par défaut : il nécessite une architecture d'exécution autorisée par la plateforme.
En l'absence d'un manifeste Runner Kubernetes/OpenShift dans ce dépôt, ces conditions
ne constituent pas une validation de déploiement sur ces plateformes.

Exemple de démarrage local sous Windows PowerShell :

```powershell
Set-Location 'D:\dev\IA\EduPilot-project\EduPilot-robot-runner'

$env:ROBOT_RUNNER_TOKEN = '<jeton-long-et-aleatoire>'
$env:ROBOT_E2E_DIRECTORY = 'D:\dev\IA\EduPilot-project\EduPilot-web\e2e'
$env:ROBOT_RESULTS_DIRECTORY = 'D:\dev\IA\EduPilot-project\robot-results'
$env:ROBOT_BASE_URL = 'http://host.docker.internal:4200'

mvn spring-boot:run
```

Le service écoute uniquement sur `127.0.0.1:8090` par défaut. Pour permettre à
un `EduPilot-ai` exécuté dans Docker Compose de l'appeler, définir explicitement
`ROBOT_RUNNER_BIND_ADDRESS=0.0.0.0`, limiter l'accès avec le pare-feu Windows et
conserver un jeton robuste. Depuis un conteneur Docker Desktop, l'URL devient :

```text
http://host.docker.internal:8090
```

Le jeton doit alors être injecté dans le client par une variable d'environnement,
jamais enregistré dans Compose ou dans le dépôt.

## Exécution dans Docker Compose

Le service Compose monte le socket Docker Desktop afin de créer des conteneurs
Robot frères. Les chemins internes au Runner ne peuvent pas être utilisés comme
sources de bind mounts par le daemon hôte, particulièrement sous Windows. Le
mode Compose utilise donc les volumes nommés `edupilot-robot-suites`,
`edupilot-robot-resources` et `edupilot-robot-results`.

Le conteneur Robot temporaire rejoint `edupilot-network`, cible
`http://web`, monte suites et ressources en lecture seule et ne reçoit jamais
le socket Docker. Voir `docs/docker-compose-phase-3.4.md` pour le démarrage.

## API et exemple complet

Les trois routes exigent l'en-tête `X-Runner-Token` :

- `POST /api/executions` démarre une exécution et répond `202 Accepted` ;
- `GET /api/executions/{id}` retourne son état ;
- `GET /api/executions/{id}/reports/{type}` expose uniquement `report.html`,
  `log.html` ou `output.xml`.

Lancement du scénario validé des élèves :

```powershell
$headers = @{ 'X-Runner-Token' = $env:ROBOT_RUNNER_TOKEN }
$body = @{
    suite = 'ouvrir-la-page-des-eleves-et-verifier-que-le-titre-eleves-est-affiche.robot'
} | ConvertTo-Json

$execution = Invoke-RestMethod `
    -Method Post `
    -Uri 'http://localhost:8090/api/executions' `
    -Headers $headers `
    -ContentType 'application/json' `
    -Body $body

$execution
```

Consultation du statut jusqu'à obtenir `PASSED`, `FAILED`, `ERROR` ou
`TIMED_OUT` :

```powershell
$status = Invoke-RestMethod `
    -Uri "http://localhost:8090/api/executions/$($execution.id)" `
    -Headers $headers
$status
```

Récupération des trois rapports :

```powershell
foreach ($report in 'report.html', 'log.html', 'output.xml') {
    Invoke-WebRequest `
        -Uri "http://localhost:8090/api/executions/$($execution.id)/reports/$report" `
        -Headers $headers `
        -OutFile (Join-Path $PWD $report)
}
```

Les résultats bruts sont également écrits sous
`ROBOT_RESULTS_DIRECTORY\<identifiant>`. Le conteneur Robot est supprimé après
la fin ou le timeout ; les rapports restent disponibles sur l'hôte.

## Isolation et limites

- seuls les fichiers `.robot` directement présents dans `e2e/tests` et dont le
  nom respecte la liste blanche syntaxique sont exécutables ;
- les tests et ressources sont montés en lecture seule, les résultats dans un
  répertoire séparé ;
- le conteneur est non privilégié, en lecture seule, sans capacités Linux, avec
  `no-new-privileges` et des limites CPU, mémoire et processus ;
- aucun argument, montage, chemin de sortie ou nom d'image n'est fourni par le
  client HTTP ;
- les états sont conservés en mémoire et sont perdus au redémarrage du service ;
- aucune expiration automatique des états ou des répertoires de résultats n'est
  encore appliquée ; leur rétention doit être administrée séparément ;
- le service ne vérifie pas lui-même la disponibilité d'Angular avant le
  lancement ; une indisponibilité apparaît comme un échec Robot ;
- l'accès Docker Desktop et l'exécution Chromium de bout en bout doivent être
  validés sur Windows, car ils ne sont pas accessibles depuis tous les Sandbox.

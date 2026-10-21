# Scholar MBA AI Module

Ce module Spring Boot (`scholar-mba-ai`) est dédié aux fonctionnalités d'intelligence artificielle pour le projet Scholar MBA.

## Technologies

*   Spring Boot 3.3
*   Java 21
*   Spring Web
*   Lombok
*   Spring Validation
*   OpenAPI / Swagger (springdoc-openapi)
*   Spring WebFlux (pour WebClient)

## Architecture

Le module suit une architecture standard Spring Boot avec les packages suivants :

*   `com.scholarmba.ai.controller` : Contient les contrôleurs REST.
*   `com.scholarmba.ai.service` : Contient la logique métier.
*   `com.scholarmba.ai.dto` : Contient les objets de transfert de données.
*   `com.scholarmba.ai.config` : Contient les configurations spécifiques au module.
*   `com.scholarmba.ai.client` : Contient les clients pour les services externes (ex: OpenAI).
*   `com.scholarmba.ai.exception` : Contient les classes d'exception personnalisées.

## Endpoint de test

Un endpoint de test est disponible pour la génération de commentaires :

**POST** `/api/commentaires`

**Entrée (JSON) :**

```json
{
  "nomEleve": "Adam",
  "moyenne": 15.5,
  "matiere": "Mathématiques"
}
```

**Sortie (JSON) :**

```json
{
  "commentaire": "Excellent travail..."
}
```

## Démarrage du module

Pour démarrer le module, assurez-vous d'avoir Maven et Java 21 installés.

### Compilation et installation

```bash
mvn clean install
```

### Exécution

```bash
mvn spring-boot:run
```

Le module sera accessible sur `http://localhost:8082`.
La documentation Swagger UI sera disponible sur `http://localhost:8082/swagger-ui.html`.
Les spécifications OpenAPI seront disponibles sur `http://localhost:8082/v3/api-docs`.

## Pilotage du Robot Runner

EduPilot-ai relaie les demandes d'exécution vers le service autonome
EduPilot-robot-runner. Le jeton reste exclusivement côté serveur et doit être
identique à celui configuré sur le Runner.

Sous Windows PowerShell :

```powershell
$env:ROBOT_RUNNER_URL = 'http://127.0.0.1:8090'
$env:ROBOT_RUNNER_TOKEN = '<jeton-long-et-aleatoire>'
```

Lorsque EduPilot-ai est lancé dans Docker Desktop et que le Runner fonctionne
sur Windows :

```powershell
$env:ROBOT_RUNNER_URL = 'http://host.docker.internal:8090'
```

Le Runner doit alors écouter sur une interface accessible à Docker Desktop ;
cet accès doit rester protégé par le pare-feu Windows et par le jeton partagé.
Docker Compose injecte `ROBOT_RUNNER_URL` avec le nom de service
`http://robot-runner:8090` et lit `ROBOT_RUNNER_TOKEN` depuis le fichier local
`.env`. Le jeton ne doit jamais être écrit en clair dans `docker-compose.yml`
ni exposé aux applications Angular.

Les délais peuvent être ajustés avec `ROBOT_RUNNER_CONNECT_TIMEOUT` et
`ROBOT_RUNNER_READ_TIMEOUT`, par exemple `3s` et `10s`.

Exemple d'appel via EduPilot-ai :

```powershell
$body = @{
    suite = 'ouvrir-la-page-des-eleves-et-verifier-que-le-titre-eleves-est-affiche.robot'
} | ConvertTo-Json

$execution = Invoke-RestMethod `
    -Method Post `
    -Uri 'http://localhost:8082/api/robot-executions' `
    -ContentType 'application/json' `
    -Body $body

Invoke-RestMethod `
    -Uri "http://localhost:8082/api/robot-executions/$($execution.id)"

Invoke-WebRequest `
    -Uri "http://localhost:8082/api/robot-executions/$($execution.id)/reports/report.html" `
    -OutFile '.\report.html'
```

EduPilot-ai ne lance jamais Docker directement. Les suites autorisées et les
rapports disponibles restent contrôlés par les deux services. Les tests Maven
du client utilisent un serveur HTTP simulé et ne nécessitent ni Docker, ni le
Runner, ni Robot Framework.

## Publication des suites Robot

Une génération réussie publie désormais le contenu déterministe dans le
répertoire configuré par `ROBOT_TESTS_DIRECTORY`. La réponse contient
`published: true` uniquement après une écriture et une vérification réussies.
Une collision ajoute un suffixe numérique au nom sans modifier ni écraser le
fichier existant.

Configuration locale Windows :

```powershell
$env:ROBOT_TESTS_DIRECTORY = 'D:\dev\IA\EduPilot-project\EduPilot-web\e2e\tests'
```

Pour un futur lancement d'EduPilot-ai dans Docker, un même répertoire hôte doit
être partagé entre les composants :

- montage en lecture-écriture dans EduPilot-ai, correspondant à
  `ROBOT_TESTS_DIRECTORY` ;
- répertoire `e2e/tests` lu par EduPilot-robot-runner ;
- montage final en lecture seule dans le conteneur Robot Framework.

La configuration Compose active utilise le volume nommé partagé
`edupilot-robot-suites` :

```yaml
services:
  ai:
    environment:
      ROBOT_TESTS_DIRECTORY: /robot-suites
    volumes:
      - robot_suites:/robot-suites
```

Le répertoire configuré doit exister, ne doit pas être un lien symbolique et
doit prendre en charge les déplacements atomiques. Une publication non
atomique est refusée.

# Phase 5.6.3 — Replay explicite d’une exécution Robot

## API

`POST /api/test-projects/{projectId}/robot-executions/{executionId}/replay`

Le corps contient exclusivement `idempotencyKey`. La version, le scénario, l’environnement et la suite Robot sont relus côté serveur depuis l’exécution d’origine. Aucun chemin ni identifiant de suite fourni par le client n’est accepté.

- `201` : une nouvelle exécution Replay a été réservée et envoyée au Runner ;
- `200` : le même Replay a été retrouvé par la clé d’idempotence ;
- `400` : corps invalide ;
- `404` : origine absente ou hors projet ;
- `409` : état source interdit ou clé associée à une autre opération ;
- `401` / `503` : protection `AdminMutationFilter` refusée ou non configurée.

Seules les sources `PASSED` et `FAILED` sont admises. `STARTING`, `QUEUED`, `RUNNING`, `UNKNOWN`, `ERROR` et `TIMED_OUT` sont refusées à ce stade : aucun Replay automatique d’un résultat ambigu n’est possible.

## Intégrité

V8 ajoute `replayed_from_execution_id`. La référence est nullable pour l’historique antérieur, auto-référence interdite, et la clé étrangère composite `(replayed_from_execution_id, project_id)` garantit que l’origine appartient au même projet. Les suppressions restent `RESTRICT`.

Le Replay réutilise le lanceur versionné existant : environnement actif/configuré, version `PUBLISHED`, intégrité physique de la suite et claim durable `STARTING` sont revalidés. Les rapports et le statut de l’origine ne sont jamais modifiés.

## Limites

Le contrôle administratif actuel est transitoire et ne constitue pas un RBAC métier. Aucun bouton Angular ne doit exposer le token. Le source Robot est immuable, mais les ressources Robot partagées ne sont pas encore un snapshot historisé.

## Déploiement

Cette phase ne déploie ni V8 ni le service. V8 devra être appliquée uniquement sur une base isolée après validation, avec sauvegarde et contrôle Flyway, avant tout test de Replay réel.

### Validation technique du lot 1

`FlywayV8UpgradePostgresIntegrationTest` initialise une base PostgreSQL 15 jetable à V7 avec le vrai moteur Flyway, y insère une exécution historique, puis lance Flyway sans cible. Il vérifie V8, les contraintes et l'index, l'absence de modification de la ligne historique, puis relance Flyway et vérifie qu'il n'existe toujours qu'une seule ligne V8. Le test est intentionnellement ignoré lorsque Testcontainers ne peut pas atteindre Docker.

`integration/Test-ReplayBackendLot.ps1 -ConfirmRun` lance ce test d'abord et échoue si son rapport Surefire le marque ignoré ; seulement ensuite il lance toute la suite Maven. Il ne vise pas Compose, `edupilot-it` ou un Replay réel. Il privilégie `EduPilot-ai\mvnw.cmd` seulement si celui-ci fonctionne avec Java 21 ; en son absence, il emploie `maven:3.9.11-eclipse-temurin-21` avec le code source et le cache Maven montés dans le conteneur. Avant le test Flyway, il vérifie réellement le socket `/var/run/docker.sock` depuis un conteneur Linux avec `docker:27-cli`; la suite échoue si Testcontainers est ignoré ou ne peut pas démarrer PostgreSQL.

### Procédure contrôlée proposée pour `edupilot-it`

À exécuter uniquement après autorisation explicite, depuis la racine du projet et après vérification de la sauvegarde V7 :

```powershell
$compose = @('-p', 'edupilot-it', '--env-file', '.\integration\.env.integration', '-f', '.\docker-compose.integration.yml')
docker compose @compose ps
docker compose @compose exec -T postgres psql -U edupilot_it -d edupilot_it -c "SELECT version, success FROM edupilot_test.flyway_schema_history ORDER BY installed_rank;"
docker compose @compose exec -T postgres psql -U edupilot_it -d edupilot_it -c "SELECT count(*) AS executions FROM edupilot_test.test_robot_execution; SELECT count(*) AS reports FROM edupilot_test.test_robot_execution_report;"
```

Après accord pour appliquer V8, reconstruire uniquement AI ; son Flyway configuré sur `classpath:db/test-platform` applique V8 au démarrage :

```powershell
docker compose @compose up -d --build --no-deps ai
docker compose @compose logs --tail=200 ai
docker compose @compose exec -T postgres psql -U edupilot_it -d edupilot_it -c "SELECT version, success FROM edupilot_test.flyway_schema_history WHERE version = '8';"
docker compose @compose exec -T postgres psql -U edupilot_it -d edupilot_it -c "SELECT conname FROM pg_constraint WHERE conrelid = 'edupilot_test.test_robot_execution'::regclass AND conname LIKE 'test_robot_execution_replayed_from%';"
```

Le contrôle API initial ne doit jamais utiliser le token administrateur : il vérifie seulement que le filtre bloque la mutation, donc ne réserve aucune exécution :

```powershell
Invoke-WebRequest -Method POST -Uri 'http://localhost:18082/api/test-projects/<projectId>/robot-executions/<executionId>/replay' -ContentType 'application/json' -Body '{"idempotencyKey":"read-only-security-check"}'
```

La réponse attendue est `401 ADMIN_TOKEN_INVALID`. Un test de Replay autorisé, avec un nouvel idempotencyKey et une source PASSED/FAILED, est une étape distincte qui requiert une autorisation explicite.

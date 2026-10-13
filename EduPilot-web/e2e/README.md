# Tests end-to-end Robot Framework

Les suites Robot utilisent Browser Library et Chromium headless pour verifier
EduPilot-web sans modifier les sources applicatives ni les ressources
Kubernetes.

## Structure

- `tests/` contient les suites fonctionnelles.
- `resources/common.robot` factorise l'ouverture/fermeture navigateur et les
  assertions de navigation communes.
- `config/` externalise les URLs par environnement.
- `results/`, `results-k8s/` et `results-openshift/` separent les rapports.

## Environnements

- Docker Compose : `config/docker_compose.py`, URL `http://web`
- Kubernetes : `config/kubernetes.py`, URL `http://host.docker.internal:4201`
- OpenShift : `config/openshift.py`, valeur par defaut identique a Kubernetes,
  a remplacer par la route OpenShift exposee quand elle sera disponible

L'URL peut aussi etre surchargee avec la variable d'environnement `BASE_URL`.

## Docker Compose

Ce mode demarre PostgreSQL, le backend et le frontend de test. Il conserve les
assertions metier de `tests/eleves.robot`, notamment la verification du statut
`GET /api/eleves` et des eleves migres.

Depuis la racine du depot :

```sh
docker compose -f EduPilot-web/e2e/docker-compose.e2e.yml up \
  --build --abort-on-container-exit --exit-code-from robot
docker compose -f EduPilot-web/e2e/docker-compose.e2e.yml down --volumes --remove-orphans
```

Les rapports sont ecrits dans `EduPilot-web/e2e/results/docker-compose/`.

## Kubernetes sans partage du lecteur D:

Quand Docker Desktop ne partage pas le lecteur du projet, utiliser un conteneur
temporaire et `docker cp`. Le lanceur PowerShell automatise ce flux :

```powershell
.\EduPilot-web\e2e\run-robot-docker-cp.ps1 -Environment kubernetes -Suite kubernetes_navigation.robot
```

Equivalent manuel :

```sh
docker create --name edupilot-robot-k8s marketsquare/robotframework-browser:18.9.1 \
  bash -lc "mkdir -p /home/pwuser/results && robot --variablefile /tmp/config/kubernetes.py --outputdir /home/pwuser/results /tmp/tests/kubernetes_navigation.robot"
docker cp EduPilot-web/e2e/tests edupilot-robot-k8s:/tmp/tests
docker cp EduPilot-web/e2e/resources edupilot-robot-k8s:/tmp/resources
docker cp EduPilot-web/e2e/config edupilot-robot-k8s:/tmp/config
docker start -a edupilot-robot-k8s
docker cp edupilot-robot-k8s:/home/pwuser/results/. EduPilot-web/e2e/results-k8s
docker rm edupilot-robot-k8s
```

Pour OpenShift, utiliser le meme schema avec `config/openshift.py` et copier les
rapports dans `results-openshift/`.

```powershell
.\EduPilot-web\e2e\run-robot-docker-cp.ps1 -Environment openshift -Suite kubernetes_navigation.robot
```

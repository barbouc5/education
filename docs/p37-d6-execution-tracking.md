# P3.7 — Suivi des exécutions D6 dans Angular

Analyse et correction du 29 octobre 2026. Aucun appel à P3.7, démarrage Docker,
test Robot, changement de certification, publication ou écriture SQL directe.
Les changements locaux préexistants dans les autres fichiers sont conservés.

## Diagnostic

- Le panneau `VersionExecutionPanelComponent` conservait le reçu du lancement
  (`QUEUED`) et la liste persistée, sans synchronisation Runner.
- `ExecutionDetailComponent` faisait des GET persistés au chargement et un POST
  `/refresh` seulement au clic. Le suivi du circuit historique dans
  `ScenariosComponent` ne suivait pas ces exécutions versionnées D6.
- `VersionedRobotExecutionService.get()` lit PostgreSQL. Seul `refresh()`
  interroge le Runner, contrôle sa corrélation, persiste le résultat et capture
  les métadonnées des rapports terminaux. Aucun changement de ce service.
- Le détail utilisait `forkJoin(execution, reports)` : une erreur de métadonnées
  empêchait aussi l'affichage d'une exécution pourtant lisible.
- Le message d'accès refusé existant ne concernait déjà que 401/403 ; 404,
  erreurs réseau et 5xx n'étaient pas convertis en refus d'accès. Mais 401 et
  403 étaient confondus et le code serveur n'était pas affiché.
- Avec l'identité locale actuelle du code, les GET n'exigent pas de jeton
  administrateur. Le POST `/refresh` l'exige. Le contexte projet et l'identité
  simulée sont vérifiés côté serveur dans les deux cas. Ajouter une identité
  navigateur ou affaiblir le garde d'accès ne serait pas une correction.

La cause du 401/403 effectivement reçu sur P3.7 reste à confirmer : aucun
statut/code/corps de la requête de détail ou de métadonnées n'est disponible
dans cette session. Le test HTTP avec le filtre et l'identité locale réels
établit les garanties du dépôt, pas celles de l'image déployée.

## Correction

- Service partagé `ExecutionTrackingService` : POST `/refresh` toutes les deux
  secondes, au plus 150 échéances, sans chevauchement ni reprise automatique
  après une erreur. L'en-tête administratif utilise le même mécanisme que
  l'actualisation manuelle ; aucun accès direct du navigateur au Runner.
- Suivi des exécutions actives connues du panneau et du détail, après reçu ou
  relecture persistée. Seuls STARTING, QUEUED et RUNNING sont suivis. UNKNOWN
  et les autres états terminaux ne sont pas interrogés automatiquement.
- Arrêt et annulation au changement de contexte ou à la destruction. Contrôle
  de projet, identifiant, version et environnement de chaque reçu automatique.
- Dernier statut serveur conservé en cas d'erreur ou de limite atteinte.
  Aucune transition RUNNING fabriquée, aucun appel start/replay par le suivi.
- Chargement indépendant de l'exécution et des métadonnées, avec erreurs
  séparées, nouvelle lecture des métadonnées à la réception du statut terminal
  et bouton de rechargement dédié après un échec de métadonnées.
- Messages distincts pour 401, 403, 404, 409, réseau et 5xx, avec code/statut
  conservés. Aucun refus d'accès déduit d'une absence de rapport.
- Retour sur URL de détail : relecture de l'exécution persistée et reprise du
  suivi si elle est active. Pas de reçu local inventé ni de nouveau lancement.
- Téléchargement : taille/SHA-256 toujours exigés, aucun rendu HTML des rapports,
  et blocage des réponses tardives après changement de contexte.

## Vérification dans la sandbox

Copies de travail temporaires utilisées pour les sorties de compilation.
Le `node_modules` Windows du dépôt n'a pas été remplacé ; les tests utilisent
les dépendances Linux déjà disponibles dans `/tmp/edupilot-web-check`.

Commandes exécutées depuis les copies des modules :

```bash
npm run test:d6
npm run test:unit
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=VersionedRobotExecutionControllerTest,VersionedRobotExecutionServiceTest,ProjectAccessGuardTest,RestTemplateRobotRunnerClientTest test
npm run build
```

Résultats finaux :

- D6 : 28 tests réussis, 0 échec, 0 ignoré, dont transitions directes ou avec
  RUNNING, FAILED/UNKNOWN, arrêt/annulation, non-chevauchement, limite, erreurs,
  reprise froide, métadonnées et vérification des téléchargements.
- Régression Angular : 456 cas nommés réussis, 0 échec, 1 cas D2 ignoré par
  son garde préexistant (sélecteur de projet vide), plus les contrôles du modèle
  de scénario persistant.
- Java : 46 tests réussis, 0 échec, 0 erreur, 0 ignoré. Services et client
  simulés, plus intégration HTTP MockMvc avec le garde, l'identité locale et
  le filtre administratif réels. Aucun PostgreSQL/Testcontainers utilisé.
- Compilation de production : réussie. Avertissements Angular sur des fichiers
  inclus mais inutilisés ; aucune erreur de compilation.
- `git diff --check` sur les fichiers de cette correction : réussi. Contrôle
  global : échec sur la ligne vide finale préexistante de
  `docker-compose.p37.e2e.yml:100`, laissée intacte.

## Vérification P3.7 restante

Deux GET de lecture, à exécuter séparément dans PowerShell pour distinguer
le détail des métadonnées, sans jeton ni appel `/refresh` :

```powershell
curl.exe --silent --show-error --include "http://127.0.0.1:14301/api/test-projects/00000000-0000-0000-0000-000000000001/robot-executions/5c0cb57c-01fe-4e6f-a534-2ae784bb24ec"
```

```powershell
curl.exe --silent --show-error --include "http://127.0.0.1:14301/api/test-projects/00000000-0000-0000-0000-000000000001/robot-executions/5c0cb57c-01fe-4e6f-a534-2ae784bb24ec/reports"
```

En cas de refus, relever uniquement statut et code ; comparer ensuite le même
GET directement sur l'AI à 18083 pour isoler le proxy/image du serveur.

Le déploiement Angular attend l'accord de l'utilisateur. Après accord et mise
à disposition du frontend corrigé, ouvrir le détail adressable de cette
exécution PASSED, recharger la page, vérifier le contexte et télécharger les
trois rapports si leurs métadonnées sont présentes. Ne pas cliquer Rejouer.
Le contenu des rapports reste fourni par le Runner ; sa disponibilité est
nécessaire au téléchargement, même lorsque les métadonnées sont persistées.

Les transitions ont été vérifiées avec des réponses simulées. Aucun E2E
navigateur, capture d'écran ou nouveau test Robot réel n'a été effectué.
Le suivi complet Angular et les rapports sur P3.7 restent à valider ; D6 ne
peut pas être déclaré entièrement validé à ce stade.

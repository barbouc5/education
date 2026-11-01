# P3.7 — Environnement et historique d'un nouveau projet

Projet concerné : EduPilot Test2, 23d38e21-e510-4bcc-a5aa-6f17b23c12df.

## A. Enregistrement d'environnement : correction frontend livrée

### Cause établie et limite des traces

La réponse fournie est HTTP 400 PROJECT_DATA_INVALID, field=runnerBaseUrl :
le DTO backend refuse une valeur absente/blanche. Ce n'est ni un refus de jeton,
ni un refus d'accès au projet.

Dans ProjectsComponent :
- emptyEnvironment() initialise browserBaseUrl et runnerBaseUrl à une chaîne vide.
- Le champ existait et était lié à environmentDraft.runnerBaseUrl.
- saveEnvironment() envoyait directement le brouillon, sans contrôler sa validité.
  L'attribut required seul ne constituait pas une garde du handler Angular :
  les formulaires Angular désactivent normalement la validation HTML native.
- Le callback d'erreur remplaçait toute erreur par le même message générique.

EnvironmentPayload contient bien runnerBaseUrl ; TestProjectService envoie ce
payload sans renommage ni suppression du champ. Le contrôleur reçoit un
EnvironmentRequest validé (@NotBlank, @Size(max=500)).

Le dépôt explique donc comment un brouillon initial vide pouvait être envoyé.
Les traces fournies ne montrent pas la saisie dans le navigateur : elles ne
permettent pas d'affirmer que l'utilisateur avait saisi une valeur ensuite
perdue. Aucun défaut de correspondance entre les propriétés n'est identifié.

Références :
- EduPilot-test-web/src/app/features/projects/projects.component.ts :
  formulaire vers ligne 98 ; garde et traduction REST vers lignes 265–314 ;
  emptyEnvironment vers ligne 328.
- EduPilot-test-web/src/app/core/models/project.models.ts : EnvironmentPayload.
- EduPilot-test-web/src/app/core/services/test-project.service.ts :
  createEnvironment/updateEnvironment.
- EduPilot-ai/src/main/java/com/scholarmba/ai/project/dto/EnvironmentRequest.java:11.
- EduPilot-ai/src/main/java/com/scholarmba/ai/project/controller/TestProjectController.java:58.
- EduPilot-ai/src/main/java/com/scholarmba/ai/project/controller/TestProjectExceptionHandler.java :
  invalidData.

### Sens exact de runnerBaseUrl

Malgré son nom, ce champ désigne **l'URL de l'application testée depuis Robot**.
Il ne désigne pas l'API de pilotage du Runner :
1. TestProjectService valide cette URL avec EnvironmentUrlValidator.validateRunnerUrl.
2. VersionedRobotExecutionService.launch transmet environment.runnerBaseUrl()
   comme baseUrl du VerifiedRobotExecutionSpec ou du lancement historique.
3. RestTemplateRobotRunnerClient écrit baseUrl dans le corps signé ; l'adresse
   HTTP de l'API Runner vient séparément des propriétés ROBOT_RUNNER_URL.
4. DockerRobotExecutor transmet ce baseUrl dans BASE_URL pour les tests.

Les contrôles serveur (HTTP(S), hôte, absence d'identifiants dans l'URL,
absence de query/fragment et protections contre les adresses internes non
autorisées) restent inchangés.

Configuration du dépôt :
- docker-compose.p37.e2e.yml:30 route par défaut ROBOT_RUNNER_URL vers
  http://p37-egress-sentinel:8090, surchargeable par P37_ROBOT_RUNNER_URL.
- docker-compose.yml:57 utilise http://robot-runner:8090 pour cette API.
- V1__create_test_projects.sql:52 initialise seulement l'environnement historique
  avec runner_base_url=http://web ; EDUPILOT_ALLOWED_RUNNER_HOSTS autorise web
  par défaut.
Ces valeurs ne permettent pas de déduire la cible propre à Test2 ni les valeurs
effectivement déployées. Aucune URL n'est ajoutée en dur au formulaire. Ne pas
copier l'adresse de l'API Runner dans runnerBaseUrl.

### Changements réalisés

- Libellé demandé « URL du service d'exécution Robot », accompagné d'une aide
  explicite : il s'agit de la cible vue depuis Robot, pas de son API.
- Blocage local des valeurs vides/blanches avant POST ou PUT.
- Message sous le champ : « L'URL du service d'exécution Robot est obligatoire. »
- aria-invalid, aria-describedby et annonce accessible de l'erreur.
- Effacement de l'erreur lors de la correction ou d'un nouveau formulaire.
- Utilisation de code, field et message pour les erreurs REST de validation.
  Le cas PROJECT_DATA_INVALID/runnerBaseUrl avec message NotBlank est traduit
  au message métier exact. Les autres messages de validation restent disponibles.
- 401 : jeton absent/incorrect ; 403 : permission refusée ; 404 : projet ou
  environnement introuvable ; 409 : diagnostic métier conservé ; 503
  ADMIN_API_DISABLED : administration désactivée.
- Une erreur de sauvegarde tardive ne contamine plus un autre projet consulté.
- Aucun changement de DTO, API, normalisation serveur, secret ou droit.

La validation complète de l'URL et de son hôte reste autoritaire côté backend ;
la sandbox n'effectue aucun test de connectivité vers l'application cible.

## B. Historique : diagnostic et correction proposée, non appliquée

### Parcours réel

1. POST /api/test-projects est protégé par AdminMutationFilter : jeton
   administratif de développement pour l'écriture.
2. TestProjectController.create appelle TestProjectService.createProject puis
   insère le projet. Aucune association de sécurité n'est créée.
3. ProjectContextService.selectProject ne fait qu'émettre le contexte Angular
   partagé ; il n'attribue aucune autorisation serveur.
4. GET /api/test-projects/{projectId}/robot-executions transmet l'UUID choisi.
5. VersionedRobotExecutionController.history appelle ProjectAccessGuard.requireAccess
   avant VersionedRobotExecutionService.history.
6. ProjectAccessGuard utilise CurrentActorProvider et demande PROJECT_ACCESS.
7. En P3.7, LocalDraftSecurity fournit l'acteur SIMULATED configuré au démarrage
   de l'AI. Les headers Angular ne créent pas un autre acteur. Le jeton
   administratif utilisé pour créer le projet n'ajoute aucun droit de lecture.
8. LocalDraftSecurity.require refuse si acteur différent, UUID absent de
   projects ou permission absente de permissions : 403 PROJECT_PERMISSION_DENIED.

Fichiers/méthodes déterminants :
- project/security/AdminMutationFilter : doFilterInternal.
- project/controller/TestProjectController : create et list.
- project/service/TestProjectService : createProject.
- project/security/ProjectAccessGuard : requireAccess.
- project/security/LocalDraftSecurity : constructeur (lignes 27–30),
  currentActor, require (lignes 47–49).
- robot/scenario/execution/VersionedRobotExecutionController : history.
- robot/scenario/execution/VersionedRobotExecutionService : history.

Les chemins Java ci-dessus sont relatifs à
EduPilot-ai/src/main/java/com/scholarmba/ai/.

### Comparaison historique / nouveau projet

Le dépôt Compose configure EDUPILOT_SECURITY_LOCAL_MOCK_PROJECTS avec le seul
UUID historique 00000000-0000-0000-0000-000000000001.
23d38e21-e510-4bcc-a5aa-6f17b23c12df en est absent. La création et la sélection
n'étendent pas cette liste.

Le 403 transmis par l'utilisateur confirme un refus réel, pas une liste vide.
Dans la configuration du dépôt, l'absence du nouvel UUID explique ce refus,
tandis que le projet historique continue de fonctionner. La liste effective
du conteneur doit encore être consultée pour exclure une surcharge locale.
L'identifiant effectif de l'acteur n'a pas été extrait dans la sandbox.

Le service d'historique n'a pas besoin d'environnement ni d'exécution préalable :
une consultation autorisée sans résultats retourne 200, content=[],
totalElements=0. Un environnement valide ne corrigera pas le 403.
Inversement, corriger les autorisations ne remplira pas runnerBaseUrl.

La même garde PROJECT_ACCESS protège GET /{projectId}/environments : une création
d'environnement acceptée via le jeton administratif peut être suivie d'une
lecture des environnements refusée tant que ce défaut d'accès persiste.
Aucune garde n'est contournée ici.

### Options à valider avant intervention

**Option 1 — Configuration seule, droits identiques pour les deux projets**

Étendre explicitement la liste de projets locale aux deux UUID, sans retirer
l'ancien et sans modifier les permissions ou les contrôles.

Attention : LocalDraftSecurity applique le produit des deux listes
projects × permissions. La configuration P3.7 du dépôt contient PROJECT_ACCESS,
CREATE_DRAFT, VALIDATE_SCENARIO, PREPARE_ROBOT_SOURCE, PUBLISH_SCENARIO et
EXECUTE_SCENARIO. Ajouter le projet lui attribuerait donc l'ensemble de ces
droits configurés ; cela ne peut pas être présenté comme un simple accès
à l'historique. Cette option exige une décision explicite sur le périmètre
des droits de Test2.

Les propriétés sont lues lors de la construction de l'AI : toute mise en
service nécessaire doit être autorisée séparément. Aucune commande de
redémarrage ou de modification de configuration n'est exécutée ici.

**Option 2 — Accès limité au nouveau projet, petite évolution backend séparée**

Si Test2 doit recevoir seulement PROJECT_ACCESS, la configuration actuelle ne
peut pas l'exprimer tout en conservant les droits étendus de l'ancien projet.
Proposition à valider avant implémentation :
- ajouter une configuration locale optionnelle de permissions explicites par
  UUID, liée à LocalDraftSecurity ;
- conserver le comportement existant pour les projets de la liste historique ;
- pour un UUID additionnel explicitement configuré, utiliser uniquement son
  ensemble de permissions, sans héritage implicite des permissions globales ;
- refuser les UUID et permissions inconnus ; aucun wildcard ou accès implicite
  à la création ; conserver la restriction aux profils local/test ;
- ne modifier ni ProjectAccessGuard.requireAccess ni le contrôleur d'historique.

Fichier principal concerné : LocalDraftSecurity (constructeur, parsing et require),
avec une classe de propriétés locale si nécessaire. Adapter
LocalDraftSecurityTest et NewProjectHistoryAccessTest pour le mode additionnel.
Aucun OIDC/JWT, rôle de production ou stockage de droits en PostgreSQL.

Tests nécessaires avant une telle évolution :
- configuration existante : mêmes droits avant/après pour le projet historique ;
- nouveau projet avec PROJECT_ACCESS seul : GET historique 200 vide, mais
  publication/exécution/préparation/création refusées ;
- UUID non déclaré, acteur différent, permission inconnue et profil interdit
  refusés ; aucune extension automatique après création de projet ;
- refus HTTP 403 avant toute lecture du dépôt ; ancien projet toujours lisible.
Les tests ajoutés ici couvrent le mécanisme actuel et ses frontières ;
ils ne prétendent pas tester une nouvelle configuration par projet non implémentée.

## Vérifications PowerShell en lecture seule

Exécuter séparément. Port 14301 issu du Compose P3.7 du dépôt ; adapter à
l'origine réellement utilisée si elle diffère.

1. Définir le contexte, sans écrire :

   ```powershell
   $apiRoot = 'http://localhost:14301/api'
   $projectId = '23d38e21-e510-4bcc-a5aa-6f17b23c12df'
   ```

2. Examiner uniquement les paramètres locaux non secrets du conteneur AI :

   ```powershell
   docker inspect edupilot-p37-ai-1 --format '{{json .Config.Env}}' |
       ConvertFrom-Json |
       Where-Object { $_ -match '^EDUPILOT_SECURITY_LOCAL_MOCK_(ENABLED|ACTOR_ID|PROJECTS|PERMISSIONS)=' }
   ```

3. Consulter la cible de l'environnement historique comme référence,
   sans la recopier automatiquement dans Test2 :

   ```powershell
   Invoke-RestMethod -Method Get -Uri "$apiRoot/test-projects/00000000-0000-0000-0000-000000000001/environments" |
       Select-Object code, name, browserBaseUrl, runnerBaseUrl
   ```

4. Vérifier le statut d'une lecture minimale de Test2 :

   ```powershell
   try {
       $history = Invoke-RestMethod -Method Get -Uri "$apiRoot/test-projects/$projectId/robot-executions?page=0&size=25&sort=queuedAt%2Cdesc"
       [pscustomobject]@{ HTTP = 200; Total = $history.totalElements; Count = @($history.content).Count }
   } catch {
       $httpStatus = [int]$_.Exception.Response.StatusCode
       $businessCode = $null
       try { $businessCode = ($_.ErrorDetails.Message | ConvertFrom-Json).code } catch {}
       [pscustomobject]@{ HTTP = $httpStatus; Code = $businessCode }
   }
   ```

Aucun POST d'environnement, changement de droits ou lancement de tests proposé
dans ces commandes.

## Fichiers de cette intervention

- EduPilot-test-web/src/app/features/projects/projects.component.ts
- EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts
- EduPilot-ai/src/test/java/com/scholarmba/ai/project/controller/EnvironmentCreationContractTest.java
- EduPilot-ai/src/test/java/com/scholarmba/ai/robot/scenario/execution/NewProjectHistoryAccessTest.java
- Ce document.

Aucun fichier de production backend, Compose, migration ou modèle REST modifié.

## Vérifications réalisées

Sources copiées dans /tmp/edupilot-env-access-726cshfi, avec dépendances Linux
pour Angular et JDK 21 pour Maven. Aucun accès à une base, Docker ou Runner
durant les tests sélectionnés ; HTTP simulé et MockMvc.

| Suite | Réussis | Échoués / erreurs | Ignorés |
| --- | ---: | ---: | ---: |
| npm run test:ui | 87 | 0 | 0 |
| npm run test:workbench | 105 | 0 | 1 |
| Maven ciblé (7 classes) | 53 | 0 | 0 |
| Total | 245 | 0 | 1 |

Commande backend depuis la copie du module :
```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=EnvironmentCreationContractTest,NewProjectHistoryAccessTest,TestProjectControllerTest,TestProjectServiceTest,ProjectAccessGuardTest,LocalDraftSecurityTest,VersionedRobotExecutionControllerTest test
```

Les classes backend comptent respectivement 4, 2, 6, 8, 3, 16 et 14 tests.
Le test Workbench ignoré était déjà ignoré avant cette intervention.
Les huit nouveaux tests UI couvrent les blancs, la liaison formulaire/JSON réel
du service, le détail REST de champ, 401/403/404/409 et les erreurs tardives.
Les tests d'historique vide/refusé et d'isolation V1/V2 existants restent verts.

npm run build : réussi, cinq avertissements existants de fichiers TypeScript
inutilisés. git diff --check -- EduPilot-test-web : code 0.

## Limites et recette restante

Vérifier visuellement le libellé et l'aide du champ, son erreur, les formulaires
création/modification et le clavier sur desktop/mobile. Valider la cible réelle
de Test2 et son accessibilité depuis le réseau Runner avant toute exécution
autorisée. Le navigateur et P3.7 n'ont pas été testés depuis la sandbox.

Le 403 n'est pas corrigé dans l'environnement : choix d'autorisation à valider
avant changement de configuration ou implémentation backend.
Aucune base modifiée, aucun droit ajouté, aucune certification/activation,
publication ou exécution Robot, aucun déploiement/rebuild/redémarrage effectué.

# P3.7 — Diagnostic du HTTP 500 de lancement D6

## Mise à jour après les logs de 13:22:36 UTC

La cause de cette tentative est désormais confirmée par les logs transmis :
`ProjectRobotCatalogUnavailableException`, validation du catalogue obsolète.
Le défaut de traduction HTTP décrit ci-dessous est corrigé par l'advice D6
(409 et sous-type métier). Voir [le diagnostic et la procédure de remise en
cohérence](p37-d6-catalog-validation-obsolete.md). Le TTL n'est pas en cause dans
ce contrôle. La conclusion suivante décrit l'état antérieur à ces preuves.

## Diagnostic initial au 29 octobre 2026

La cause de l'incident affiché dans le navigateur n'est pas démontrée : il
manque son heure UTC, la réponse réseau et sa clé d'idempotence. Aucun nouveau
lancement, clic ou simulation du bouton Réessayer n'a été effectué.

Un défaut distinct est démontré dans le code et reproduit en HTTP isolé :
`VersionedRobotExecutionExceptionHandler` ne traite pas
`ProjectRobotCatalogUnavailableException`. Un refus de catalogue V4 peut donc
devenir HTTP 500 sans champ `code`, traduit correctement en `HTTP_ERROR` par
Angular. Ce défaut n'établit pas que la certification soit la cause de cet
incident ; son TTL 10d n'est pas modifié.

Le Docker accessible depuis la sandbox ne contient aucun conteneur du projet
`edupilot-p37` (lecture `docker ps -a` filtrée). Les journaux Windows ne sont
donc pas accessibles ici. Aucun conteneur n'a été démarré ou modifié.

## Preuves du dépôt

| Point | Fichier et lignes | Conclusion |
|---|---|---|
| Message de lancement | `version-execution-panel.component.ts:127` | Ce texte est affecté après l'erreur d'une soumission ; il ne vient pas de la liste des anciennes exécutions. |
| Conservation du composant | `scenario-workflow-version-workspace.component.ts:102` | Replier la section utilise `[hidden]` et conserve son état. Un redéploiement serveur ne recharge pas le JavaScript d'un onglet ouvert. |
| État initial | `version-execution-panel.component.ts:78` | La recréation du contexte efface erreur et clé ; aucune persistance de ces champs dans le stockage navigateur. |
| Changement d'environnement | `version-execution-panel.component.ts:104` | Efface la clé et le drapeau de répétition, mais laisse le texte d'erreur. Un ancien message peut donc encore être visible. |
| Conversion Angular | `robot-workflow-http.ts:69` | Conserve le statut reçu ; utilise `HTTP_ERROR` uniquement si aucun `code` chaîne n'est disponible dans le corps. Ne transforme pas 502 en 500. |
| Admission V4 | `ScenarioExecutionAdmissionService.java:49`, `DeterministicScenarioVerifier.java:131` | L'admission passe par le catalogue physique courant, avant la réservation. |
| Refus catalogue | `ProjectRobotCatalogService.java:78` | Lève `ProjectRobotCatalogUnavailableException` en cas d'inéligibilité. |
| Traduction des exceptions | `VersionedRobotExecutionExceptionHandler.java:12` | Traite PreviewException et erreurs Runner, mais pas cette exception catalogue ni les exceptions de contexte projet/environnement. |
| Ordre du lancement | `VersionedRobotExecutionService.java:63` | Admission, contexte, réservation, puis appel externe. |
| Route Runner | `RestTemplateRobotRunnerClient.java:94` | POST `<ROBOT_RUNNER_URL>/api/executions/verified`. |
| Transport Runner | `RestTemplateRobotRunnerClient.java:163` | 400 → rejet explicite 502 ; 401/403/405/409/429/5xx → indisponibilité 502 ; timeout → 504 ; 404 → exception distincte non traitée par l'advice D6. |
| Échéance après admission | `RestTemplateRobotRunnerClient.java:82` | Une autorisation déjà expirée lève IllegalArgumentException, non traitée par l'advice D6. |
| Échec après réservation | `VersionedRobotExecutionService.java:106` | Tente de persister UNKNOWN puis relance l'exception. Une erreur SQL secondaire peut masquer l'erreur initiale. |

Les chemins TypeScript sont relatifs à `EduPilot-test-web/src/app/` et les noms
Java à `EduPilot-ai/src/main/java/com/scholarmba/ai/`.

## Lecture des hypothèses

- Un refus de permission normal est 403 ; un refus `PreviewException` normal
  conserve son statut. Ils n'expliquent pas automatiquement un 500.
- Un refus V4 porté par ProjectRobotCatalogUnavailableException constitue un
  chemin démontré vers un 500 générique.
- Un environnement absent/inactif constitue un autre chemin démontré vers 500.
- Les problèmes usuels de jeton ou de transport Runner sont normalement 502,
  les timeouts 504. Un 500 AI exige une autre exception, une erreur secondaire
  ou un écart d'image ; un HTTP 500 Runner est lui-même traduit en 502 AI.
- Une course d'expiration entre admission et signature est possible, même si
  le TTL configuré est long. Ce n'est pas une preuve d'expiration actuelle.
- Un 404 Runner au lancement est aussi mal couvert par le gestionnaire D6.
- La réponse 500 affichée peut appartenir à une tentative plus ancienne du
  même composant. Un rechargement complet efface son erreur et sa clé, mais
  ne démontre pas qu'aucune exécution n'a été créée.

## Idempotence et état réel

Angular génère la clé au premier submit et la conserve sur erreur. Le bouton
de répétition rappelle la même fonction avec la même clé et le même contexte.
Aucun retry de lancement automatique n'existe.

La base impose `UNIQUE(project_id, idempotency_key)` via V6. Une répétition
compatible retourne l'exécution existante sans nouvel appel Runner ; une autre
version, un autre environnement ou une origine de rejeu différente donne un
conflit. Les contrôles d'admission et de contexte ont toutefois lieu avant la
recherche de la clé existante : une répétition peut donc être refusée avant de
retourner son reçu. Ne pas changer cet ordre pour contourner V4.

Après un reçu confirmé Angular efface sa clé. Un changement d'environnement,
de contexte ou un rechargement la perd également. Un nouveau clic Lancer crée
alors une nouvelle clé ; l'unicité ne bloque pas plusieurs demandes distinctes
sur la même version. Le risque est de répéter une intention avec une nouvelle
clé alors qu'une première exécution existe déjà.

Le DTO GET d'exécution n'expose pas `idempotency_key`. Une ligne dans la liste,
même UNKNOWN, ne peut donc pas être attribuée avec certitude à la demande en
erreur à partir de l'interface seule. La corrélation exacte nécessite la clé
du POST et une lecture SQL de la réservation. UNKNOWN reste terminal ; aucune
correction de son statut historique n'est envisagée.

État établi par l'utilisateur : `5c0cb57c-01fe-4e6f-a534-2ae784bb24ec` PASSED,
`044688c0-eb93-4a61-9577-c6e2ca5a4f54` UNKNOWN, détail et métadonnées lisibles.
État de la demande du 500 : non identifié à ce stade.

## Tests diagnostiques exécutés

Tous les fichiers de test supplémentaires et leurs sorties sont sous `/tmp`,
sans modification du code applicatif du dépôt. Le serveur HTTP de test utilise
un port aléatoire local, le contrôleur/advice réels et un service de lancement
simulé ; datasource et Flyway sont exclus. Aucun Runner, PostgreSQL ou Robot.

Commande depuis la copie `/tmp/edupilot-d6-http500-5pi_y8pg` :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=D6Http500DiagnosticTest,RestTemplateRobotRunnerClientTest,VersionedRobotExecutionServiceTest#rejectsAnIdempotencyKeyReusedForAnotherEnvironmentWithoutStartingRunner+returnsExistingExecutionForCompatibleIdempotentRetryWithoutStartingRunner+idempotentRetryOfUnknownExecutionNeverCallsRunnerAgain test
```

16 tests réussis, 0 échec, 0 erreur, 0 ignoré :

- 6 diagnostics HTTP : catalogue, environnement absent/inactif et expiration
  locale avant signature → 500 générique ; transport Runner → 502 ; conflit
  d'admission structuré → 409 ;
- 7 tests existants du client Runner ;
- 3 tests existants d'idempotence sur dépôts/Runner simulés, sans clic Angular.

Trois contrôles supplémentaires de `workflowHttpErrors` passent sans aucune
requête HTTP : 500 sans code → HTTP_ERROR ; 502 RUNNER_UNAVAILABLE conservé ;
409 PROJECT_ROBOT_CATALOG_UNAVAILABLE conservé. Aucun bouton n'est simulé.

## Collecte locale séquentielle

### 1. Préserver la trace navigateur

Ne pas recharger avant d'avoir relevé la requête existante, si elle est encore
dans Réseau : heure UTC, URL, statut, corps de réponse et seulement
environmentId/idempotencyKey du corps envoyé. Ne pas exporter de HAR complet,
d'en-têtes ou de secrets. Ne cliquer ni Lancer ni Réessayer.

### 2. Retrouver les POST de lancement dans les logs frontend

La commande ne retourne que date, chemin et statut ; ni corps ni en-têtes :

```powershell
docker logs --timestamps --tail 3000 edupilot-p37-test-web-1 2>&1 | ForEach-Object {
  if ([string]$_ -match '^(?<utc>\S+).*"POST (?<path>/api/test-projects/[^ ?"]+/scenarios/[^ ?"]+/versions/[^ ?"]+/executions) HTTP/[0-9.]+" (?<status>[0-9]{3})') {
    '{0} POST {1} HTTP {2}' -f $Matches.utc, $Matches.path, $Matches.status
  }
}
```

Une absence de ligne ne prouve rien si le conteneur a été recréé, les journaux
rotatés ou l'erreur est plus ancienne que les 3000 dernières lignes.

### 3. Extraire les classes d'exceptions AI

La sortie est limitée à l'horodatage et au nom de classe, sans message brut :

```powershell
docker logs --timestamps --tail 3000 edupilot-p37-ai-1 2>&1 | ForEach-Object {
  if ([string]$_ -match '^(?<utc>\S+).*?\b(?<type>(?:[A-Za-z_$][\w$]*\.)*[A-Z][\w$]*(?:Exception|Error))\b') {
    '{0} {1}' -f $Matches.utc, $Matches.type
  }
}
```

Comparer l'heure avec l'étape 2. Au besoin, appliquer ensuite la même commande
au conteneur `edupilot-p37-robot-runner-1`. Les messages détaillés ne seront
extraits qu'en fonction de la classe identifiée, avec filtrage des secrets.

### 4. Identifier la réservation, uniquement en lecture

Cette commande force les transactions en lecture seule et ne produit que les
colonnes nécessaires à la corrélation. Comparer la clé avec celle du navigateur.
Ne transmettre aucun jeton ; la clé d'idempotence n'est pas un jeton d'accès.

```powershell
@'
SELECT id, scenario_version_id, environment_id, idempotency_key,
       status, runner_execution_id, queued_at, started_at, finished_at, exit_code
FROM edupilot_test.test_robot_execution
WHERE project_id = '00000000-0000-0000-0000-000000000001'
  AND scenario_version_id = '0ceddf1c-18ea-4f4f-a242-1000fb3111e1'
ORDER BY queued_at DESC
LIMIT 10;
'@ | docker exec -i edupilot-p37-postgres-1 sh -c 'PGOPTIONS="-c default_transaction_read_only=on" PGPASSWORD="$POSTGRES_PASSWORD" exec psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1'
```

Si la demande est ancienne, remplacer la limite par un filtre sur sa clé
validée ; ne pas conclure à l'absence de réservation sur cette seule liste.

### 5. Vérifier le contexte actuel seulement si nécessaire

Lecture d'éligibilité, sans renouvellement :

```powershell
curl.exe --silent --show-error --include "http://127.0.0.1:18083/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/eligibility"
```

Ce résultat décrit le présent, pas l'état V4 lors d'un ancien POST. La route
actuelle du Runner et son TTL peuvent ensuite être inspectés par une liste
blanche de variables ; ne jamais afficher `Config.Env` en entier. Le Compose
du dépôt contient bien `ROBOT_CERTIFICATION_TTL: 10d`, la route AI vers le
sentinel par défaut et sa surcharge P37_ROBOT_RUNNER_URL. Les deux services
référencent le même IT_ROBOT_RUNNER_TOKEN, sans preuve de leur valeur effective
dans les conteneurs Windows.

## Corrections proposées, non appliquées

1. Ajouter à l'advice D6 un traitement de ProjectRobotCatalogUnavailableException
   retournant 409 avec PROJECT_ROBOT_CATALOG_UNAVAILABLE et le statut V4,
   comme les autres contrôleurs. Tester refus avant réservation et avant Runner.
2. Traiter explicitement les erreurs de contexte projet/environnement et
   l'expiration entre admission et signature, sans catch-all masquant les bugs.
   Les statuts/codes exacts de ces cas doivent suivre les contrats existants.
3. Distinguer un 404 Runner de lancement d'un 404 de consultation ; ne pas le
   convertir en exécution absente côté AI si une réservation existe déjà.
4. Ne pas laisser une erreur de persistance UNKNOWN masquer silencieusement
   l'erreur Runner initiale ; conserver les deux diagnostics avec corrélation.
5. Côté UI, effacer l'ancien texte lors d'un changement d'environnement et
   envisager un horodatage de l'échec. Ne pas persister une autorisation ou
   fabriquer un reçu à partir de la liste historique.

Ces propositions ne sont pas une attribution de la cause P3.7. Aucun changement
fonctionnel n'est appliqué avant la corrélation. Aucun changement de sécurité,
HMAC, V4, TTL, ordre d'admission ou règle d'idempotence n'est proposé.

Reprise D6 : conserver les deux exécutions historiques, identifier d'abord la
demande en erreur et sa réservation, puis corriger seulement le chemin confirmé.
Toute nouvelle exécution, publication, reconstruction ou recréation de
conteneur attend l'autorisation explicite de l'utilisateur.

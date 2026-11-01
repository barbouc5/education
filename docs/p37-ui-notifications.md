# P3.7 — Notifications communes et diagnostic Historique

## Architecture et fichiers

Le composant existant `ui-toast.component.ts` est réutilisé, avec ses mécanismes
de positionnement sous l'en-tête, fermeture et nettoyage. Aucun framework ajouté.

Fichiers de cette intervention :
- `src/app/shared/ui/ui-toast.component.ts` : quatre variantes, icônes distinctes,
  titre facultatif, durée configurable, événement de fermeture ; sortie
  `UiToastOutletComponent` utilisant le même composant.
- `src/app/shared/ui/ui-notification.service.ts` : service commun, état en mémoire.
- `src/app/app.component.ts` : une sortie globale ; nettoyage à la navigation
  et à la destruction.
- `src/app/features/execution-history/execution-history.component.ts` :
  migration des messages temporaires et séparation des états de lecture,
  validation des filtres et métadonnées.
- `src/app/features/projects/projects.component.ts` : succès des sauvegardes.
- `src/app/features/robot-catalog/robot-catalog.component.ts` : confirmation des
  mutations réussies ; abonnement de mutation nettoyé à la destruction.
- `src/app/shared/ui/ui.spec-runner.ts` : adaptations et tests supplémentaires.
- Ce document.

Les chemins ci-dessus sont relatifs à `EduPilot-test-web`.

## Fonctionnement

`UiNotificationService.show(tone, message, { title?, durationMs? })` utilise
`success`, `error`, `warning`, `info`. Le ton error réutilise la palette danger
de `UiMessageComponent`.

| Variante | Durée avant début de fermeture |
| --- | --- |
| SUCCESS | 5 s |
| ERROR | 10 s |
| WARNING | 8 s |
| INFO | 8 s |

Une seule notification est visible. Un nouvel événement différent remplace le
précédent ; un doublon actif (mêmes ton, message, titre et durée) ne relance pas
le timer. La même information peut être réémise après fermeture pour un nouvel
événement. Aucune donnée de notification n'est persistée.

Le remplacement recrée le composant par identifiant : l'ancien timer, le timer
de fondu, ResizeObserver et les écouteurs resize/scroll sont nettoyés. Une
fermeture tardive ne peut pas retirer une notification de remplacement.

Position fixe en haut à droite, sous l'en-tête, sans occupation verticale dans
le contenu. Largeur mobile adaptée, texte avec retour à la ligne. La fermeture
manuelle utilise un bouton natif avec libellé accessible et focus visible.
Les erreurs ont role alert / aria-live assertive ; les autres variantes,
role status / aria-live polite. Les icônes sont décoratives. Aucun déplacement
automatique du focus. Le fondu de 180 ms est désactivé visuellement par
prefers-reduced-motion ; la suppression DOM reste différée de 180 ms.

## Messages migrés et conservés

| Page | Notifications temporaires |
| --- | --- |
| Historique | Information multi-projets à chaque entrée, limite de deux éléments à comparer, sélection effacée explicitement ou après vrai changement de projet. L'information multi-projets n'est pas réémise au filtrage. |
| Projets | Projet enregistré ; environnement enregistré. Ancien bandeau de succès supprimé. |
| Catalogues Robot | Confirmation d'une mutation enregistrée, après succès API uniquement. |
| Historique, erreurs de lecture | Toast précis avec statut HTTP et code métier sûr ; état persistant de lecture impossible avec réessai conservé. |
| Historique, métadonnées | Toast d'erreur ; indisponibilité et réessai persistants dans les métadonnées, indépendants de la liste. |

Messages volontairement conservés :
- Projets : validation de technicalKey, doublon à corriger, conflit de révision,
  refus d'écriture et erreurs de chargement. Ils exigent une correction ou
  expliquent une indisponibilité ; ils ne disparaissent pas après un délai.
- Historique : dates invalides dans les filtres ; projet absent/inaccessible ;
  état de lecture impossible et métadonnées indisponibles, avec réessai.
  Les compteurs de résultats sont masqués lors d'un échec de lecture.
- Catalogues : conflit de configuration avec Recharger, erreurs de champs,
  rapport de validation logique, états d'éligibilité, certification et preuves
  de préparation locale. Ce sont des états métier, pas des notifications.
- Scénarios et sous-composants : erreurs de lecture de scénario/version,
  provenance, validation métier, préparation, publication, refus d'exécution
  et demande non confirmée avec sa clé d'idempotence. Les pages effectives sont
  `ScenarioWorkflowCenterComponent`, son workspace de version et
  `ScenarioVersionComponent`. Les résultats et preuves restent persistants.
- Détail et comparaison d'exécutions : indisponibilités, accès refusés,
  intégrité et téléchargements refusés restent lisibles dans leur contexte.
- Chargements, états vides et résultats réellement retournés restent en place.

Aucun toast ne constitue une preuve de certification, publication ou exécution.

## Diagnostic du nouveau projet « EduPilot Test2 »

### Démontré dans le code

L'ancien message « Historique indisponible ou filtres invalides. » était produit
par le callback error de tout appel d'historique. Il ne distinguait ni le statut
HTTP ni le code métier. Il n'était pas produit par une réponse 200 vide.

La requête est :
`GET /api/test-projects/{projectId}/robot-executions`.
Le projet sélectionné fournit le chemin. Les filtres appliqués transmettent
page, size, sort et les critères facultatifs ; les valeurs vides/undefined
sont omises par `RobotExecutionHistoryService`. Les dates deviennent des ISO.
Un vrai changement de projet efface les critères dépendants, à l'exception
d'un contexte URL ou d'un état pertinent mémorisé pour ce même projet.

Tests ajoutés : la sélection d'un autre projet sans contexte hérité envoie
page=0, size=25, sort=queuedAt,desc, sans scénario, version ou environnement
précédents. Une réponse content=[], totalElements=0 produit un état vide,
aucune erreur et aucun toast d'erreur. Les réponses et erreurs tardives d'un
ancien contexte sont ignorées. V1/V2 restent isolées par les tests existants.

Le backend vérifie PROJECT_ACCESS avant la lecture
(`VersionedRobotExecutionController.history`, ligne 46 au moment de l'analyse).
`VersionedRobotExecutionService.history` construit une page même vide :
le dépôt compte puis liste les résultats, bornés par project_id. Aucune
exécution préalable n'est requise.

En revanche, `TestProjectController.list` retourne les projets via le service
sans `ProjectAccessGuard`. Créer/lister un projet n'accorde donc pas
PROJECT_ACCESS sur son historique.
`LocalDraftSecurity.require`, lignes 47–49, refuse un projet absent de sa liste
locale explicite avec 403 PROJECT_PERMISSION_DENIED.

Les fichiers du dépôt `docker-compose.p37.e2e.yml:24` et
`docker-compose.yml:48` ne déclarent que le projet
00000000-0000-0000-0000-000000000001 dans EDUPILOT_SECURITY_LOCAL_MOCK_PROJECTS.
Un nouveau projet n'y est pas ajouté automatiquement.

### Ce qui reste à confirmer dans P3.7

La cause exacte de la requête observée ne peut pas être établie sans son statut
HTTP, son code et la configuration effective de l'image déployée. Le refus
d'accès par la liste locale est une hypothèse étayée par le dépôt, pas un log
observé dans cette sandbox.

Le frontend affiche désormais distinctement :
- 400 : paramètres refusés, à vérifier ;
- 401 : identité non reconnue ;
- 403 : refus d'accès par le serveur ;
- 404 : projet ou route d'historique introuvable ;
- statut 0 : problème de connexion ;
- autres échecs : lecture échouée avec HTTP et code métier.

Le corps d'erreur brut n'est jamais affiché : seul un code métier majuscules,
chiffres/underscores de longueur bornée est repris. Aucun token, header,
stacktrace ou secret n'est ajouté à l'interface.

### Vérifications locales en lecture seule, une étape à la fois

1. Dans l'onglet Réseau du navigateur, relever la requête GET réellement refusée :
   chemin (projectId), paramètres, statut et code JSON. Ne pas partager les
   headers d'authentification. Vérifier que le projectId correspond réellement
   à EduPilot Test2, et si les critères viennent d'un lien ou de la session.

2. Récupérer les noms et identifiants sans déclencher d'action métier. Le port
   14301 est celui du fichier Compose P3.7 du dépôt ; adapter l'origine à celle
   réellement utilisée par le navigateur si elle diffère.

   ```powershell
   $apiRoot = 'http://localhost:14301/api'
   $projects = Invoke-RestMethod -Method Get -Uri "$apiRoot/test-projects"
   $projects | Select-Object id, name
   ```

3. Affecter l'UUID exact lu à l'étape précédente, puis tester une lecture sans
   critère de scénario/version. Le script n'affiche que des métadonnées.

   ```powershell
   $projectId = '<UUID exact de EduPilot Test2>'
   try {
       $history = Invoke-RestMethod -Method Get -Uri "$apiRoot/test-projects/$projectId/robot-executions?page=0&size=25&sort=queuedAt%2Cdesc"
       [pscustomobject]@{ HTTP = 200; ProjectId = $projectId; Total = $history.totalElements; Count = @($history.content).Count }
   } catch {
       $httpStatus = [int]$_.Exception.Response.StatusCode
       $businessCode = $null
       try { $businessCode = ($_.ErrorDetails.Message | ConvertFrom-Json).code } catch {}
       [pscustomobject]@{ HTTP = $httpStatus; ProjectId = $projectId; Code = $businessCode }
   }
   ```

4. Si le résultat est 403 PROJECT_PERMISSION_DENIED, consulter uniquement les
   deux paramètres non secrets nécessaires de l'AI (adapter le nom du conteneur
   si nécessaire). Ne pas afficher l'ensemble de l'environnement.

   ```powershell
   docker inspect edupilot-p37-ai-1 --format '{{json .Config.Env}}' |
       ConvertFrom-Json |
       Where-Object { $_ -match '^EDUPILOT_SECURITY_LOCAL_MOCK_(PROJECTS|PERMISSIONS)=' }
   ```

Un 200 vide confirme l'absence normale d'exécutions pour cette requête. Si
l'appel minimal réussit mais pas l'appel du navigateur, comparer les critères
et le contexte transmis. En cas de 400, conserver les paramètres exacts pour
diagnostiquer le filtre refusé. En cas de 5xx, consulter séparément les journaux
AI autour de cette lecture, sans relancer Robot.

Si le 403 et l'absence du projet dans la liste locale effective sont confirmés,
la correction doit être une intervention de configuration séparée et autorisée :
ajouter explicitement le seul UUID nécessaire à l'identité locale appropriée,
en conservant le contrôle PROJECT_ACCESS et les permissions minimales.
Ne pas ajouter de wildcard ni désactiver le garde. L'AI lit ces propriétés
à sa construction : toute remise en service nécessaire doit être validée
séparément. Aucune telle intervention n'est effectuée ici.

## Validation sandbox

Exécutée depuis une copie isolée du module avec les dépendances Linux existantes,
car node_modules du poste est destiné à Windows.

| Commande | Réussis | Échoués | Ignorés |
| --- | ---: | ---: | ---: |
| npm run test:ui | 79 | 0 | 0 |
| npm run test:workbench | 105 | 0 | 1 |
| Total | 184 | 0 | 1 |

Le test Workbench ignoré est préexistant (« Workflow Center garde l'IA par défaut
et permet le mode déterministe sans mutation automatique », sélecteur vide).
Les vérifications Workbench comprennent les Catalogues et la conception
déterministe. Les nouveaux tests UI couvrent quatre variantes et délais,
titre, icônes, ARIA, focus, fermeture manuelle, dédoublonnage, remplacement,
durée personnalisée, nettoyage des timers et navigation ; historique vide,
six catégories d'erreur HTTP, réessai de lecture, erreurs tardives, limite de
comparaison, métadonnées et validation des dates indépendante de la lecture.

npm run build : réussi, avec cinq avertissements existants de fichiers
TypeScript inutilisés. git diff --check -- EduPilot-test-web : code 0.

## Recette visuelle restante

Vérifier dans le navigateur les quatre couleurs, le positionnement desktop/mobile
sous l'en-tête, le retour à la ligne des messages longs, les boutons de fermeture
au clavier et le focus visible, ainsi que prefers-reduced-motion.
Vérifier succès de sauvegarde sur un environnement autorisé, navigation puis
retour Historique, état vide, refus réel et réessai de lecture.
Les tests JSDOM ne constituent pas une validation visuelle ou Docker.

Aucune modification backend, base, droits, certification ou contrat REST.
Aucun déploiement Docker, aucune publication ni exécution Robot effectués.

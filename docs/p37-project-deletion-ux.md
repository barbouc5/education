# P3.7 — Admissibilité et corbeille des projets

## Diagnostic du refus observé

Le dialogue existant chargeait `GET /api/test-projects/{projectId}/deletion-options?type=PROJECT`.
`DeletionExceptionHandler.domain` renvoie le texte « Accès ou opération refusée
par le serveur. » pour les codes métier non explicitement traduits, dont
`PROJECT_PERMISSION_DENIED`. Ce texte seul ne démontre ni un blocage par des
dépendances ni même un HTTP 403 : une indisponibilité de l'identité peut aussi
emprunter ce traitement générique.

Cas reproduit par un test utilisant réellement `LocalDraftSecurity` :

- Identité simulée autorisée uniquement au projet historique
  `00000000-0000-0000-0000-000000000001` avec PROJECT_ACCESS.
- Requête de lecture des options du nouveau projet
  `23d38e21-e510-4bcc-a5aa-6f17b23c12df`.
- Réponse **HTTP 403** :
  `{"code":"PROJECT_PERMISSION_DENIED","message":"Accès ou opération refusée par le serveur."}`.
- Origine : `DeletionService.inspect` → `ProjectAccessGuard.requireAccess` →
  `LocalDraftSecurity.require`. Le refus arrive avant toute requête SQL de
  dépendances. Ce n'est pas une liste vide, ni une dépendance métier.

`docker-compose.p37.e2e.yml` configure dans le dépôt une allowlist contenant
uniquement le projet historique. La création administrative d'un projet ne lui
accorde pas automatiquement PROJECT_ACCESS. Cela explique le cas reproductible
avec cette configuration. **La réponse réseau et les éventuelles surcharges de
configuration du P3.7 déployé n'ont pas été consultées** : le code exact de
l'incident réel reste à confirmer dans l'onglet Réseau du navigateur.
Aucun droit, rôle, jeton ou allowlist n'a été modifié.

## Interface Projets

- Chaque carte affiche nom, badge de statut puis icône SVG `trash-2`, sans
  dépendance UI supplémentaire ni texte permanent de suppression.
- Corbeille rouge seulement si le serveur confirme l'admissibilité ; grise si
  dépendances, permissions insuffisantes ou vérification impossible ; neutre
  pendant la vérification.
- Le bouton reste focusable avec `aria-disabled`, et son gestionnaire bloque
  l'ouverture et tout DELETE lorsqu'il n'est pas admissible.
- Tooltip personnalisé, `role="tooltip"`, relié par `aria-describedby`, affiché
  au survol, au focus et au toucher. Escape le ferme. Un état interdit donne le
  motif, pas une action de suppression.
- Les motifs de dépendance utilisent les données serveur. Les nombres de
  scénarios, versions publiées, exécutions, rapports et certifications restent
  strictement filtrés sur le projet. Une version publiée n'est pas présentée
  comme un scénario publié pour éviter de confondre les compteurs.
- Les erreurs 403 expliquent les droits manquants, les 401 le jeton administratif
  absent/invalide ; réseau, sécurité indisponible ou 5xx n'autorisent jamais une
  suppression. ADMIN_API_DISABLED indique explicitement l'indisponibilité des
  opérations administratives.
- L'ancienne action dans « Informations générales / Actions du projet » est
  retirée. Le dialogue existant est réutilisé ; le nom du projet reste visible
  même si la nouvelle vérification échoue.
- Le nom exact doit toujours être saisi. L'ouverture relit les options ; le
  DELETE vérifie encore permissions, jeton, confirmation et dépendances dans sa
  transaction. Aucune admissibilité de carte ne vaut autorisation définitive.
- Après 409, aucun retry DELETE automatique : options relues, nom saisi effacé,
  motif conservé dans le dialogue et état de la carte mis à jour.
- Après suppression confirmée, filtres conservés et liste relue. Seuls les détails
  du projet supprimé sont fermés et seul un contexte de travail supprimé est
  effacé. La consultation d'une autre carte ne sélectionne aucun projet.

Le composant partagé de confirmation reçoit des options explicites activées
seulement par Projets. Ses valeurs par défaut conservent les interfaces Scénarios
et Catalogues ; leurs templates n'ont pas été modifiés.

## API additive et sécurité

Nouvel endpoint :

`GET /api/test-projects/{projectId}/project-deletion-options`

Il utilise les mêmes `DeletionService.options` et `Options` :

```json
{
  "name": "Nom réel",
  "token": "Jeton de comparaison serveur",
  "allowed": false,
  "blockers": ["3 scénarios associés.", "5 exécutions à conserver."]
}
```

Exemple de structure, pas de donnée injectée dans l'interface réelle.
La réponse est `Cache-Control: no-store`. Le filtre administratif existant
contrôle cette nouvelle lecture (GET et HEAD), puis PROJECT_ACCESS est vérifié
par le service. Le header est le `X-EduPilot-Admin-Token` déjà utilisé pour les
écritures. Cela permet de ne pas annoncer une suppression possible avec un jeton
invalide. Les données de dépendance ne sont jamais exposées lors d'un refus
PROJECT_ACCESS.

Le GET historique `/deletion-options` garde ses règles d'accès et sa structure.
Tous les DELETE existants, leurs confirmations, protections et codes restent
conservés. Les motifs du projet sont enrichis avec des nombres réels, sans
changer la règle d'admissibilité. Les autres types de suppression ne changent
pas. Aucune migration nouvelle ; V16 est conservée octet pour octet.

## Chargement maîtrisé

Une lecture par projet après chargement de la liste, avec quatre requêtes au
maximum en parallèle. Les résultats sont conservés par identifiant dans la page.
Les rendus Angular, filtres, détails et changements de projet de travail ne
relancent pas ces lectures. `trackBy` conserve l'identité des cartes.

Un rechargement de liste, une création/modification/suppression confirmée ou
l'enregistrement d'un environnement relancent les contrôles. Le changement de
jeton invalide immédiatement les états, puis groupe les frappes avec un délai
de 250 ms. Les anciennes souscriptions sont annulées ; les réponses tardives
ne remplacent pas les nouveaux états. La destruction nettoie souscriptions et
délai. Les réponses de liste obsolètes sont aussi ignorées.

Ce n'est pas une API batch : elle réutilise les transactions et autorisations
par projet sans exposer un nouveau contrat multi-projets. Un contrôle préalable
n'est pas un abonnement aux modifications effectuées par un autre utilisateur ;
le dialogue puis le DELETE assurent les nouvelles vérifications.

## Fichiers de cette intervention

Frontend :

- `EduPilot-test-web/src/app/features/projects/projects.component.ts`
- `EduPilot-test-web/src/app/features/projects/project-delete-action.component.ts` (nouveau)
- `EduPilot-test-web/src/app/shared/ui/delete-action.component.ts`
- `EduPilot-test-web/src/app/shared/ui/deletion.service.ts`
- `EduPilot-test-web/src/app/shared/ui/ui.spec-runner.ts`

Backend et tests :

- `EduPilot-ai/src/main/java/com/scholarmba/ai/cleanup/DeletionController.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/cleanup/DeletionService.java`
- `EduPilot-ai/src/main/java/com/scholarmba/ai/project/security/AdminMutationFilter.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/cleanup/DeletionControllerTest.java`
- `EduPilot-ai/src/test/java/com/scholarmba/ai/cleanup/DeletionPostgresIntegrationTest.java`

Documentation : `docs/p37-project-deletion-ux.md`.
Les autres changements préexistants du workspace restent hors de ce lot.

## Validation et reconstruction manuelle

Les tests Angular concernés couvrent position/couleurs, tous les états, motifs,
clavier/survol/toucher, absence de DELETE interdit, permissions retirées avant
ouverture, contrôle renouvelé, conflit 409, file de quatre requêtes, absence de
lectures par rendu et rejet des réponses tardives.

Les tests backend vérifient le nouveau GET avec/sans jeton, le HEAD protégé,
PROJECT_ACCESS et sa reproduction avec identité locale, la compatibilité du GET
historique, les nombres SQL par projet et toutes les protections de suppression
existantes. Les fixtures de publications/exécutions ne déclenchent aucun Runner
ni aucune publication physique.

Les commandes de reconstruction suivantes sont **fournies uniquement pour une
exécution manuelle après validation**, depuis la racine, si ces fichiers/projet
Compose correspondent à votre déploiement P3.7 :

```powershell
$compose = @('-p','edupilot-p37','--env-file','integration/.env.integration',
  '-f','docker-compose.integration.yml','-f','docker-compose.p37.e2e.yml')
docker compose @compose config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Configuration Compose invalide.' }
docker compose @compose build ai test-web
if ($LASTEXITCODE -ne 0) { throw 'Reconstruction échouée.' }
```

Les deux images sont concernées par l'endpoint additif. Aucune commande de
démarrage, certification, activation ou suppression P3.7 n'est nécessaire pour
la reconstruction. Conserver les variables et surcharges réellement utilisées
dans votre environnement ; ne pas modifier les permissions pour ce test.

À vérifier dans le navigateur après déploiement effectué par l'équipe :

1. Onglet Réseau : endpoint, HTTP, `code` et `message` du refus réel ; confirmer
   notamment PROJECT_PERMISSION_DENIED ou ADMIN_TOKEN_INVALID sans publier les
   jetons ni les secrets.
2. Corbeille à droite des badges ACTIVE/INACTIVE, rouge uniquement sur projet
   réellement admissible, motifs exacts pour les autres projets.
3. Sur desktop/mobile : titres longs, aucune superposition, tooltip au survol,
   au toucher et au clavier, Escape et focus du dialogue natif.
4. Nom exact, Annuler, changement de droits/dépendances entre carte et dialogue,
   conservation des données après conflit ; tester toute suppression seulement
   sur des fixtures jetables expressément autorisées, jamais le projet historique.
5. Réseau : aucune lecture supplémentaire par rendu, filtre ou ouverture des
   détails ; sélection du projet de travail et navigation V1/V2 inchangées.

JSDOM ne mesure pas le rendu réel ni le confinement de focus natif du navigateur.
Aucun Docker, Robot Framework, accès aux données P3.7 ou changement de droits n'a
été exécuté pendant cette intervention.

## Résultats des tests de ce lot

Exécution dans une copie synchronisée sous
`/tmp/edupilot-project-delete-ux/check`, avec dépendances Node Linux et Java 21.
Aucun node_modules Windows remplacé.

| Commande / suite | Réussis | Échoués | Ignorés |
| --- | ---: | ---: | ---: |
| `npm run test:ui` | 120 | 0 | 0 |
| `npm run test:workbench` | 105 | 0 | 1 |
| Backend ciblé, 4 classes | 83 | 0 | 0 |
| **Total sans recompter les relances** | **308** | **0** | **1** |

Les 16 tests UI ajoutés couvrent la nouvelle interaction Projets. Les 104 tests
précédents continuent de passer. Backend : DeletionControllerTest 25,
DeletionPostgresIntegrationTest 30, AdminMutationFilterTest 25,
ProjectAccessGuardTest 3. Le contrôleur a été relancé seul après ajout du contrôle
`Cache-Control: no-store` : 25/25, déjà compris dans les 83.

Commandes backend depuis la copie `EduPilot-ai` :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=DeletionControllerTest,DeletionPostgresIntegrationTest,AdminMutationFilterTest,ProjectAccessGuardTest -Dedupilot.deletion.scratch-port=55479 test
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=DeletionControllerTest test
```

Les 30 tests PostgreSQL ont utilisé un cluster natif de test temporaire sous
`/tmp/edupilot-deletion-check/pgdata`, port 55479, rôle `deletion_test`, bases
jetables à noms générés. Aucune connexion à l'environnement P3.7. Ils incluent
la migration V16 sur fixtures et les refus/rollbacks/concurrences existants.

Le test Workbench ignoré préexistait : « Workflow Center garde l’IA par défaut
et permet le mode déterministe sans mutation automatique » (sélecteur projet
vide). Détail Workbench : D2 70 réussis / 1 ignoré, déterministe 13 et catalogue 22.

`npm run build` : réussi ; cinq avertissements préexistants de fichiers
TypeScript inutilisés, aucun nouvel avertissement.

`git diff --check -- EduPilot-test-web` : réussi, code 0.
Le diff des fichiers backend de ce lot et les deux nouveaux fichiers ont aussi
été vérifiés. Le contrôle global conserve le signalement préexistant de ligne
vide à la fin de `docker-compose.p37.e2e.yml:100`, hors de cette intervention.

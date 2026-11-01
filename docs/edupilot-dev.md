# EduPilot — point d'entrée de développement IT

Pour le parcours automatisé courant (`Start`, `Update`, `Verify`, rotation et
préparation Kubernetes), utiliser [le guide d'exploitation](edupilot-operations.md).
Les commandes Compose et l'initialisation manuelle ci-dessous restent des détails
de diagnostic. Le Compose unifié active désormais la maintenance V4 locale et une
politique explicite d'opérations locales ; les preuves V4 et permissions restent
vérifiées côté serveur. Angular ne demande plus de jeton technique.

## Périmètre et diagnostic

`docker-compose.dev.yml` réutilise les six services de
`docker-compose.integration.yml` via `extends`, sous le nom **edupilot-it**.
Une seule base, un seul AI, un seul test-web et un seul catalogue du projet
`00000000-0000-0000-0000-000000000001` servent les deux modes Angular.
Il ne faut pas fusionner ce fichier avec les overlays P3.7 ou Ollama Lab.

Causes et corrections de configuration :

| Constat | Cause dans le code / correction |
|---|---|
| `DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE`, HTTP 503 | `DeterministicPreviewCodec.requireKey()` : identifiant vide ou clé active de moins de **32 octets UTF-8**. Une clé montée seule ne fournit pas l'identifiant. Configuration IT externe avec identifiant stable de secours et import `configtree:`, indépendant du Sentinel et de V4. |
| Sécurité locale incomplète | `LocalDraftSecurity` exige `local` (seuls profils `local` et éventuellement `test`), activation explicite, identité, projets et permissions. Ces paramètres sont maintenant explicites. |
| Conflit cible Web | IT passe de `14200` à **14201**, P3.7 reste inchangé. L'adresse interne Runner reste `http://web`, indépendante du port hôte. |
| Génération Ollama réelle | AI utilise `http://host.docker.internal:11434/api/generate`, `gemma2:2b`, capture désactivée. Aucun Sentinel dans cette stack ; celui de P3.7 reste intact. |
| Budget proxy | Montage Nginx réservé à IT : mêmes routes existantes, délai de lecture de 300 s pour previews/génération. Aucun endpoint ni changement du pipeline. |
| Échec au premier démarrage : `host not found in upstream "ai"` dans Web | Le graphe Compose est acyclique, mais le Nginx cible résolvait AI avant son démarrage. Montage `integration/dev-web.nginx.conf` réservé à IT : DNS Docker `127.0.0.11`, upstreams variables résolus à la requête. Même résolution dynamique pour test-web afin de suivre une recréation AI. |
| Configuration locale embarquée | `.dockerignore` AI exclut `application-local.yml`, ignoré par Git mais auparavant copiable dans l'image. Les valeurs nécessaires sont fournies explicitement à l'exécution. |

Les moteurs, prompts, mapping, validateurs, Angular, migrations et mécanismes V4/V17
ne sont pas modifiés. Le Runner garde son image IT existante (sans rebuild), ses
clés IT, son digest Robot, ses ressources et ses paramètres de certification.
Seuls son ordonnancement et un contrôle de disponibilité TCP sont ajoutés.

### Correction du démarrage Nginx

L'ordre Compose reste `postgres → api → web → robot-runner → ai → test-web`
(AI attend aussi PostgreSQL). Le fichier Nginx cible embarqué dans l'image contient
un `proxy_pass http://ai:8082` pour `/api/commentaires`. Nginx exigeait donc de
résoudre AI dès son démarrage, alors que Compose attendait Web sain avant Runner,
puis Runner sain avant AI. C'était un cycle **effectif de disponibilité**, pas un
cycle déclaré dans `depends_on`. Ajouter simplement `web depends_on ai` aurait
créé un véritable cycle Compose.

La configuration montée utilise `resolver 127.0.0.11 valid=5s ipv6=off` et
`proxy_pass $ai_upstream` / `$api_upstream`, sans suffixe URI. La résolution a lieu
à la requête, les chemins/query strings sont conservés, et la page statique peut
être servie avant AI. Une route vers un backend absent retourne 502 ; elle ne
retourne pas un faux succès. Le DNS est actualisé après recréation du backend.
Le Nginx embarqué de `EduPilot-web` et les environnements P3.7/Lab ne changent pas.
Un seul `up --build --wait` démarre les six services dans l'ordre déclaré ; aucun
démarrage manuel service par service n'est ajouté à la procédure.

## Ressources conservées et conditions préalables

Les quatre volumes `edupilot-it-postgres`, `edupilot-it-suites`,
`edupilot-it-resources`, `edupilot-it-results` et le réseau
`edupilot-it-network` sont **externes obligatoires**. Leur absence bloque le
démarrage au lieu de créer une base vide. Ils doivent appartenir à l'IT déjà
validée ; ne pas créer des volumes vides pour contourner ce contrôle.

Pré requis : Docker Desktop démarré, Compose **2.24.4 minimum** (`!override`),
Ollama local démarré avec `gemma2:2b`, image `edu-pilot-robot-runner-service:it`
et image Robot par digest déjà présentes. Le Runner possède le socket Docker :
il contrôle le daemon et peut accéder à d'autres conteneurs/à l'hôte, malgré le
réseau IT distinct. Ce point d'entrée réutilise ce privilège existant, il ne le
rend pas anodin et ne démarre pas de certification automatiquement.

Conserver `integration/.env.integration`, ses mots de passe, jetons et chemins de
clés Ed25519 IT. Ne jamais utiliser ceux de P3.7 ou du Lab. Ne pas afficher un
`docker compose config` complet : ses variables interpolées contiennent des secrets.
Utiliser `config --quiet` pour la vérification locale.

L'identité par défaut est `00000000-0000-0000-0000-000000000002`. Si la remise
en service IT a utilisé une autre identité, conserver cette identité via
`IT_LOCAL_ACTOR_ID` dans le fichier d'environnement avant reprise. Une preview
reste liée à son créateur ; ne pas changer d'identité pour la consommer.

Les permissions configurées sont explicitement : `PROJECT_ACCESS,CREATE_DRAFT,`
`VALIDATE_SCENARIO,PREPARE_ROBOT_SOURCE,PUBLISH_SCENARIO,EXECUTE_SCENARIO`.
Elles ne déclenchent aucune validation/publication/exécution et ne contournent pas
V4/V11. V17 limite l'accès au projet historique et aux attributions persistées
de l'identité, dans cette même liste de permissions. Le jeton administratif
existant reste requis pour les opérations auxquelles il s'applique.

## Clé HMAC persistante — préparation unique

Le dossier par défaut est `.edupilot-secrets/integration/dev-design-hmac`, ignoré
par Git. Il contient :

```text
edupilot.robot.deterministic-preview.integrity-key-id         (si ID IT déjà existant)
edupilot.robot.deterministic-preview.integrity-key
edupilot.robot.deterministic-preview.integrity-previous-keys  (facultatif)
```

Ce dossier est monté en lecture seule, sans création automatique côté Docker.
`SPRING_CONFIG_ADDITIONAL_LOCATION=file:/run/config/it-design.properties` charge
le fichier versionné `integration/dev-design.properties` monté en lecture seule.
Il fournit `it-design-hmac-v1` comme identifiant stable lorsque le fichier ID est
absent, et importe le dossier de clés. Un fichier ID existant reste prioritaire.
Le secours peut être configuré par `IT_DESIGN_HMAC_KEY_ID` dans `.env.integration` ;
ne pas changer l'identifiant de preuves déjà signées. Un fichier ID explicitement
vide reste invalide : il doit être diagnostiqué, pas masqué.

La priorité Spring Boot 3.3 a été exécutée en test avec le véritable
`application.yml` et le véritable codec : propriétés d'environnement canoniques
> configtree importé > document externe qui l'importe > `application.yml` embarqué.
Les variables `DETERMINISTIC_PREVIEW_INTEGRITY_*` ne sont que des alias utilisés
dans les placeholders YAML ; leur absence n'empêche pas l'import du configtree.
Avec les deux fichiers valides, l'ancien import direct fonctionne déjà. Le cas
« fichier clé seulement, aucun ID » reproduit le refus ; la configuration corrigée
crée une preview authentifiée avec cette même clé, sans créer de fichier ID.
Le nom canonique du codec est `edupilot.robot.deterministic-preview.integrity-key`,
avec `integrity-key-id` et `integrity-previous-keys` sous le même préfixe.
La clé n'est ni une variable d'environnement, ni une couche d'image, ni un secret
versionné. Sauvegarder le dossier avec protection d'accès et sauvegarde chiffrée.
Le script Windows restreint les ACL lors du premier provisionnement.

**S'il existe déjà une clé D6 IT**, garder sa valeur et son identifiant originaux.
Utiliser le dossier IT d'origine en définissant, dans `.env.integration`, uniquement
son chemin, par exemple `IT_DESIGN_HMAC_DIRECTORY=C:/chemin/IT/design-hmac`.
Si la clé provenait d'une surcharge temporaire, la sauvegarder dans les fichiers
de propriétés ci-dessus sans changer ses octets UTF-8 ; ne pas créer une autre clé
pour remplacer une clé utilisée. Ne rien copier de P3.7 ou du Lab.

Seulement si **aucune clé IT n'a jamais été utilisée**, provisionner une première
clé (32 octets aléatoires représentés en Base64 ; le HMAC utilise le texte UTF-8) :

```powershell
.\integration\Initialize-ITDesignKey.ps1 -Create
```

Ce script ne remplace aucun fichier existant et n'affiche aucune clé. Une clé
absente/invalide ou un fichier ID vide provoque un échec sans réparation automatique.
Un dossier avec seulement une clé valide utilise le secours stable, sans créer de
fichier ID. Sans `-Create`, le script vérifie uniquement la configuration. Pour un
secours personnalisé, passer `-KeyId` avec la même valeur que `IT_DESIGN_HMAC_KEY_ID`.
Avec un autre dossier, passer aussi
`-Directory 'C:/chemin/IT/design-hmac'` et faire correspondre le chemin Compose.

Rotation existante : `integrity-previous-keys` contient
`ancien-id=base64url-des-octets-de-cle[,autre-id=...]`. IDs uniques, format
`[A-Za-z0-9._-]{1,64}`, chaque ancienne clé décodée fait au moins 32 octets.
La clé active signe les nouvelles preuves ; les anciennes permettent de vérifier
les provenances déjà persistées. Conserver leurs valeurs tant que ces preuves
sont nécessaires. Une rotation nécessite une décision explicite et un rechargement
AI ; elle ne s'effectue pas au démarrage normal. Ne jamais générer une clé éphémère
à chaque redémarrage de Windows, Docker ou AI.

## Commandes depuis la racine du dépôt — PowerShell 5.1

Vérification sans modification :

```powershell
docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml config --quiet
```

Après préparation unique de la clé, **une commande démarre les six services** :

```powershell
docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml up -d --build --wait --wait-timeout 600
```

Le cache Docker conserve les couches inchangées d'API/Web. Le Runner n'a pas de
section `build` dans la configuration effective : son image certifiée est réutilisée.
Les dépendances attendent PostgreSQL → API → Web → Runner → AI → test-web ;
AI attend aussi PostgreSQL directement. Ne pas utiliser `--remove-orphans` sur
la reprise d'une IT précédemment surchargée.

Flyway AI utilise les migrations existantes dans `edupilot_test`, le backend
celles de `scholar_ai`, dans la même base IT. Aucun fichier de migration ajouté ou
modifié. Avant la première reprise avec des images plus récentes, vérifier et
sauvegarder la base selon la procédure IT habituelle : le démarrage applicatif
peut appliquer les migrations existantes encore en attente. Les données ne sont
pas réinitialisées. Une certification reste liée à son manifeste/version signés.

Vérification de santé et admissibilité, sans écrire en base :

```powershell
.\integration\Test-EduPilotDev.ps1
```

Pour contrôler **la création effective d'une preview déterministe** après reprise,
et non uniquement Healthy (un POST, aucun DRAFT, aucune exécution) :

```powershell
.\integration\Test-EduPilotDev.ps1 -CreateDeterministicPreview
```

Le script vérifie HTTP 201, le projet, `VALID`, `ASSEMBLED`, les deux keywords,
`/eleves` et le titre `élèves`. Le secret n'est jamais envoyé au navigateur.
Ce contrôle écrit une preview de test IT ; il est désactivé par défaut et n'est
jamais exécuté par les healthchecks périodiques. Aucun nouvel appel après timeout.

Pour la correction HMAC seule, aucune image ne nécessite de rebuild. Commande de
relance unique, qui réapplique les montages/propriétés et recharge AI :

```powershell
docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml up -d --no-build --wait --wait-timeout 600
```

Arrêt, sans suppression des conteneurs, réseaux, volumes ou clés :

```powershell
docker compose -p edupilot-it --env-file integration/.env.integration -f docker-compose.dev.yml stop
```

Ne jamais utiliser `down -v`. Après redémarrage Windows/Docker Desktop, démarrer
Ollama puis rejouer la commande `up` ci-dessus. Aucun nouveau provisionnement de clé.

Adresses : test-web **http://127.0.0.1:14300/scenarios**, cible Web **14201**,
AI **18082**, Runner **18090**, PostgreSQL **15432**, tous sur loopback.
Les services utilisent leurs DNS internes (`ai`, `api`, `web`, `postgres`,
`robot-runner`), pas les ports hôtes. PostgreSQL et Runner restent exposés comme
dans IT ; aucune exposition supplémentaire n'est ajoutée.

## Recette réelle des deux modes, sans changement de session

Ne pas confondre ces essais avec les tests automatisés simulés. Dans **la même
session Angular**, garder le même projet `00000000-0000-0000-0000-000000000001`.
Vérifier d'abord que `GET .../robot-catalog/eligibility` retourne `ELIGIBLE` et que
`GET .../robot-catalog/design-eligibility` retourne une admissibilité logique.
Ne pas appeler `prepare-local` ou `certify` automatiquement en cas de refus.

1. Dans **Nouveau scénario → Génération structurée sans IA**, choisir navigation
   `/eleves` et vérification du titre `élèves`, puis générer la preview et confirmer
   la création du DRAFT. Attendre les deux keywords avec ces arguments exacts.
2. Sans recharger ni redémarrer, basculer vers **Génération avec IA**. Saisir
   `Ouvrir la page des élèves de l'application et vérifier que le titre de la page est élèves`.
   Vérifier compréhension `COMPLETE`, mapping `MAPPED`, assemblage `ASSEMBLED`,
   `/eleves` et `élèves`, puis créer explicitement le DRAFT.
3. Refaire le mode structuré avec `/cours` et le titre `Cours`.
4. Refaire le mode IA avec
   `Ouvrir la page des cours et vérifier que son titre est Cours.`
   Conserver tout diagnostic réel, notamment `BUSINESS_REQUIREMENT_OMITTED` ou
   `MAPPING_ARGUMENT_INVALID`. Aucun ajustement de prompt/catalogue pour obtenir
   un faux succès. Un refus doit empêcher la création du DRAFT de ce cas.

Endpoints attendus : `POST /deterministic-previews`, puis
`POST /scenarios/from-deterministic-preview` pour le structuré ;
`POST /test-specifications/previews`, puis `POST /scenarios/from-preview` pour IA,
tous sous `/api/test-projects/{projectId}`, via le proxy test-web.
Une preview D6 signée admise par la création DRAFT prouve aussi la vérification
serveur du HMAC ; ne pas demander le secret au navigateur.

Conserver pour chaque cas : horodatage UTC, projet, mode, statut HTTP/codes,
previewId, scenarioId/versionId, étapes/arguments, capture écran et référence
d'image AI/test-web. La console Network doit montrer uniquement les appels du
mode choisi, sans fallback. Les quatre créations sont des données de test IT
autorisées ; ne pas nettoyer automatiquement les scénarios existants ou créés.
Ne pas publier ni exécuter Robot pour cette recette de création DRAFT.

## Problèmes applicatifs distincts et limites

- Les omissions et arguments IA invalides sur `/cours` ne sont pas causés par la
  clé D6. Les validations doivent continuer à les bloquer explicitement.
- Le keyword de titre lit `app-page-header` et ignore la casse. La génération
  d'un plan avec `Cours` ne constitue pas une preuve d'exécution du scénario.
- Le client Ollama applicatif utilise un `RestTemplate` sans délais explicites ;
  le budget proxy n'est pas un timeout applicatif et n'annule pas sûrement un
  appel modèle ou une preview côté serveur après déconnexion du navigateur.
  Ne pas réessayer automatiquement après un timeout ambigu.
- `ELIGIBLE` dépend de la date, de la version/manifeste, de la signature Ed25519
  et des preuves SHA-256 persistées. Une ancienne réussite ou un conteneur sain
  n'est pas une preuve d'admissibilité actuelle. Aucune recertification ici.
- Les healthchecks utilisent `wget` des images Alpine existantes et `bash` de
  l'image Runner JDK. Leur fonctionnement effectif doit être confirmé dans les
  images IT sur Docker Desktop ; le contrôle Runner est TCP, pas une certification.

## Vérifications réalisées dans le sandbox

### Sonde de preview : contrat REST et encodage Windows

Le POST `/api/test-projects/{projectId}/deterministic-previews` retourne HTTP 201
et un `PreviewReceipt`. Les étapes sont dans `assembly.plan.steps` ; chaque
`RobotStep` contient `keyword` et un tableau `arguments`. La sonde exige exactement,
dans cet ordre :

```json
[
  {"keyword":"Aller a la page EduPilot","arguments":["/eleves"]},
  {"keyword":"Verifier le titre de page","arguments":["élèves"]}
]
```

Le chemin JSON de l'ancienne assertion était correct. En revanche, l'utilisation
de `.Content` dépend du décodage HTTP de PowerShell : sous Windows PowerShell 5.1,
une réponse JSON UTF-8 sans charset peut être décodée avec un encodage historique.
La corruption des accents et son rejet par l'assertion sont reproduits sur fixture.
Sans les octets de la réponse Windows ayant échoué, cette cause reste à confirmer
pour cet essai précis ; aucun défaut du moteur déterministe n'est démontré.

La sonde lit désormais les octets de `RawContentStream` en UTF-8 strict. Elle exige
HTTP 201, deux étapes ordonnées, leurs noms exacts et un unique argument chaîne
exact par étape. Elle ne normalise ni ne répare les valeurs métier. Un écart indique
l'étape et, pour les arguments, les unités Unicode attendues/reçues. Aucun DRAFT
n'est créé, aucune relance automatique du POST n'est effectuée.

Vérification locale sans Docker ni HTTP, puis vérification réelle Windows :

```powershell
.\integration\Test-EduPilotDev.ps1 -SelfTest
.\integration\Test-EduPilotDev.ps1 -CreateDeterministicPreview
```

Aucun rebuild ou redémarrage Compose n'est nécessaire pour ce correctif de script.
Vérifications de ce correctif : 18 contrôles PowerShell réussis sous PowerShell
7.4.13 Linux (décodage historique simulé), 19 tests statiques Python réussis et
19 tests Java réussis, sans échec ni test ignoré. Le nouveau test MockMvc vérifie
le statut 201 et la sérialisation réelle du contrôleur, les deux étapes et le titre
UTF-8, avec dépendances d'autorisation/catalogue/persistance simulées. Commande
Java dans la copie temporaire décrite ci-dessous :

```text
mvn -o -f <copie-temporaire>/pom.xml -Dedupilot.dev.design-config=<depot>/integration/dev-design.properties -Dtest=DeterministicPreviewConfigurationTest,DeterministicPreviewServiceTest test
```

Windows PowerShell 5.1 natif et le POST sur le Docker Desktop IT de l'utilisateur
restent à vérifier ; ces tests ne prouvent pas la réussite de cette preview réelle.

Résultats du 1er novembre 2026 :

| Commande / périmètre | Résultat |
|---|---|
| `python3 integration/test_dev_config.py` | 19 réussis, aucun échec/ignoré ; inclut résolution Compose, import HMAC/ID stable, DNS/ancêtres de démarrage et vérification fonctionnelle opt-in |
| `python3 integration/test_dev_nginx_startup.py --run` | 1 test Docker réel réussi, aucun échec/ignoré : frontends sans AI/API, cinq routes après apparition des backends simulés, puis après recréation des backends sans redémarrer les frontends |
| `python3 integration/test_ollama_lab_config.py` | 15 réussis, aucun échec/ignoré |
| `python3 integration/test_ollama_lab_runner_config.py` | 12 réussis, aucun échec/ignoré |
| Java ciblé, commande ci-dessous, incluant configuration Spring réelle | 253 réussis, aucun échec/erreur/ignoré |
| Initialisation ACL et scripts Windows PowerShell 5.1 | Non exécutés sur Windows dans le sandbox |
| Preview D6 signée via service réel + propriétés Spring réelles | Réussie avec clé synthétique de 64 octets et dépôt simulé ; HMAC vérifié, deux étapes `/eleves` + titre `élèves`, stabilité après rechargement et clé intacte |
| Preview/DRAFT réel IT Windows | Non exécuté : ressources IT absentes du daemon accessible ; script opt-in fourni pour HTTP 201 via proxy Angular |
| Ollama réel → preview → DRAFT IT | Non exécuté pour la même raison |
| Alternance dans une même session Angular | Non exécutée ; recette ci-dessus |

Les premiers tests statiques ont signalé deux attentes incorrectes du nouveau
test (champ `ipam` normalisé par Compose et nom de projet de la configuration de
référence). Les assertions ont été corrigées pour comparer les ressources de
`edupilot-it`, sans modifier les contrôles d'isolation.

Java exécuté avec JDK 21/Maven 3.9.11 hors ligne dans une copie temporaire du module
AI, sans `application-local.yml`, avec cette sélection :

```text
mvn -o -f <copie-temporaire>/pom.xml -Dedupilot.dev.design-config=<depot>/integration/dev-design.properties -Dtest=DeterministicPreviewConfigurationTest,DeterministicPreviewServiceTest,DeterministicPreviewSemanticValidatorTest,LogicalDesignWorkflowTest,LocalDraftSecurityTest,CreatorProjectPermissionsTest,CertifiedCatalogEligibilityServiceTest,TestSpecificationAnalysisServiceTest,BusinessRequirementCoverageTest,BusinessToRobotMappingServiceTest,DeterministicRobotPlanAssemblerTest,RobotPlanPreviewServiceTest,RobotPlanPreviewAnalysisContractTest,RobotPlanPreviewControllerTest,DraftScenarioCreationServiceTest,CapturedOllamaRobotNameReplayTest test
```

Ce sont des tests de services avec dépendances simulées, dont les cinq réponses
Ollama capturées rejouées hors ligne. Ils ne prouvent pas une exécution réelle IT.
Les 10 nouveaux tests de configuration exécutent le chargement YAML/configtree
Spring Boot 3.3 et l'injection `@Value` du codec, avec fichiers synthétiques : ancien
import complet, reproduction clé sans ID, preview corrigée/rechargement, priorité
du fichier ID, environnement canonique contre alias YAML, clé absente/trop courte,
ID explicitement vide, conservation des anciennes clés de vérification. Le premier
essai de cette suite a révélé sept erreurs de chemin du fichier de configuration
dans la copie temporaire ; le chemin est désormais explicite pour cette exécution.
Le daemon accessible ne contient aucun des quatre volumes IT ni le réseau IT.
Le test Nginx utilise uniquement une stack éphémère `edupilot-nginx-smoke-*`,
l'image locale existante `edu-pilot-web:1.0`, deux frontends et deux backends Nginx
simulés. Aucun build/pull, secret, volume de données, PostgreSQL, Ollama ou Runner.
La stack temporaire est supprimée à la fin. Il ne s'agit pas d'un contournement
du démarrage IT : l'apparition tardive des mocks est précisément la condition
testée. L'option `--image edu-pilot-web:it` permet le même test avec l'image locale
IT, sans la reconstruire. Aucun démarrage IT, appel Ollama, certification ou POST
de création n'a été exécuté ici. Il serait incorrect d'y créer une base vide et de la
présenter comme la base IT validée. **Le critère final d'acceptation reste à
confirmer sur le Docker Desktop qui héberge réellement edupilot-it.**

# Exploitation EduPilot : local automatisé et préparation Kubernetes

## Commandes locales (Windows PowerShell 5.1)

Depuis la racine du dépôt, Docker Desktop démarré :

```powershell
.\integration\EduPilot.ps1 -Command Start
.\integration\EduPilot.ps1 -Command Update
.\integration\EduPilot.ps1 -Command Verify
.\integration\EduPilot.ps1 -Command Stop
```

`Start` utilise exclusivement `edupilot-it` et les six services du Compose unifié.
Il construit les applications, conserve l'image Runner présente, attend les
healthchecks puis contrôle l'admissibilité fonctionnelle. `Update` vérifie aussi
les checksums Flyway AI de la nouvelle image contre la base en cours avant de
remplacer les services. Flyway applique ensuite les migrations existantes sous
son verrou habituel ; aucun `repair`, baseline automatique ou nettoyage.
Le backend métier conserve sa validation Flyway au démarrage.

Première installation : si fichier d'environnement, état IT et volumes IT sont
tous absents, le script crée les secrets locaux protégés, la paire Ed25519 IT,
la clé HMAC et son ID, puis les quatre volumes et le réseau IT. Il faut disposer
de l'image Robot au digest certifié utilisé par le Compose et d'Ollama avec
`gemma2:2b`. OpenSSL local est utilisé pour Ed25519 ; à défaut, le générateur
existant utilise son conteneur OpenSSL temporaire. Ce n'est pas une certification.
L'absence d'un prérequis reste une erreur, jamais une raison de changer de digest.

Une installation existante ne crée **aucun** secret de remplacement. Si son
fichier d'environnement, une clé ou un volume manque : restaurer l'original et
vérifier le contexte Docker. Une installation initiale interrompue est également
arrêtée pour examen, sans réinitialisation automatique. Les overrides de secrets
dans l'environnement du processus sont refusés : `.env.integration` fait foi.

`Verify` est en lecture seule côté application : six services, proxy Angular,
API cible/PostgreSQL, DESIGN_READY, V4 ELIGIBLE, modèle Ollama et connexion depuis
AI. Le contrôle HMAC est effectué par AI avant sa disponibilité fonctionnelle.
Une connexion Ollama ou un modèle listé ne prouve pas la fidélité du LLM.

Test fonctionnel explicite (crée quatre previews, aucun DRAFT, aucune exécution) :

```powershell
.\integration\EduPilot.ps1 -Command Verify -Functional
```

Il appelle réellement D6 puis Ollama pour `/eleves`/`élèves` et `/cours`/`Cours`,
via le même proxy Angular, sans reconfiguration. Chaque réponse doit être 201 et
contenir exactement navigation puis vérification du titre, avec les arguments
exacts. Une omission ou un refus de mapping doit faire échouer le test, sans retry.
La session navigateur et la création DRAFT restent des vérifications distinctes.

## Ce qui a été automatisé et ce qui reste protégé

| Sujet | Mécanisme et limites |
|---|---|
| HMAC D6 | Import configtree existant, ID stable, secret persistant, validation au lancement via `DeterministicSigningStartupCheck`. Le codec et ses signatures sont inchangés. |
| Démarrage/concurrence | Verrou de fichier exclusif autour de la commande locale ; fichiers secrets créés avec `CreateNew`. Aucun remplacement lors d'un redémarrage. |
| Certification V4 | `LocalCatalogMaintenance` contrôle le projet de démonstration toutes les heures, dès le démarrage. ELIGIBLE est réutilisé sans écriture ni Runner. Première certification sans historique ou certification expirée : appel à `LocalDemoCatalogPreparationService`, donc validation logique, Runner physique, Ed25519, SHA-256, persistance, preuve et activation ordinaires. Nouvelle admission V4 obligatoire avant succès. |
| Refus V4 | Changement de version, manifeste incompatible, signature/preuve invalide ou profil incohérent : examen requis. Pas de recertification automatique pour effacer un échec d'intégrité. Les erreurs de Runner restent bloquantes ; aucune attestation fabriquée. |
| Concurrence V4 | Verrou de session PostgreSQL par projet pendant toute la préparation, en plus des contrôles transactionnels/versionnés V4 existants. |
| Permissions locales | `LocalOperationAuthorization`, opt-in explicite, profils uniquement `local`/`test`, identité simulée et droits persistants V17 existants. Projet et permission vérifiés avant accès au service. Origines navigateur autorisées explicitement, requêtes cross-site refusées. |
| Angular | Formulaire de jeton supprimé ; l'ancien stockage est effacé, jamais relu. `getAdminToken()` retourne une chaîne vide pour conserver les signatures des composants existants. Aucun jeton technique injecté par Nginx ou envoyé au navigateur. Les refus 401/403 du serveur restent visibles. |
| Administration | Le jeton global reste nécessaire aux API administratives non incluses dans la politique locale. L'édition du catalogue depuis Angular n'est pas implicitement autorisée ; sa maintenance technique est effectuée côté serveur. |

Les opérations locales autorisées sont explicitement listées dans le Compose :
gestion projet, suppression de brouillons, archivage, préparation, publication,
exécution/rejeu. La suppression requiert aussi CREATE_DRAFT et PROJECT_ACCESS ;
les validations historiques, filiations et dépendances protégées restent contrôlées
par les services existants. Publication/exécution ne sont jamais déclenchées par
le démarrage ou le diagnostic. Le socket Docker du Runner conserve ses privilèges
sur le daemon ; son réseau dédié ne constitue pas une protection contre ce risque.

Rotation volontaire, avec interruption AI/test-web, sauvegarde protégée et
conservation de toutes les anciennes clés de vérification :

```powershell
.\integration\EduPilot.ps1 -Command RotateKey -ConfirmRotation
```

Un marqueur d'interruption empêche un redémarrage sur une rotation partielle.
Restaurer alors ensemble les fichiers de la sauvegarde `.rotation-backup-*`.
Ne pas purger les anciennes clés tant que des preuves persistées en dépendent.

## Audit des versions : pas de fusion destructive

Les versions métier de scénario, la révision administrative du projet (V14), la
version de configuration Robot, le manifeste certifié, le digest de l'image Robot,
les ID de clés et les checksums Flyway désignent des objets différents. Aucune
n'est supprimée ou réécrite. Les révisions et numéros continuent d'être calculés
par les transactions existantes ; un déploiement n'incrémente pas la configuration
du catalogue. Les images Kubernetes sont référencées par digest. Une migration
incompatible impose une sauvegarde et un plan de retour arrière spécifique : un
retour à une ancienne image ne constitue pas une annulation de migration SQL.

## Kubernetes/OpenShift : préparation, pas validation d'un cluster

Une seule solution : Kustomize, dans `deploy/kubernetes`. Les quatre applications
réutilisent leurs images ; PostgreSQL est un service persistant externe, et le
Runner existant reste sur un hôte Docker dédié. Aucun socket Docker ni privilège
hôte n'est monté dans les pods applicatifs. Le catalogue de chaque environnement
doit y être réellement certifié ; aucune preuve IT/P3.7/Lab n'est copiée.

Les bases prévoient probes techniques distinctes du contrôle V4, ressources,
services DNS stables, Nginx avec résolution dynamique et port 8080, système de
fichiers en lecture seule avec `/tmp` éphémère et jeton Kubernetes non monté.
La variante Kubernetes ajoute UID/GID/fsGroup 10001. La base OpenShift laisse SCC
attribuer UID et groupes ; le stockage doit autoriser ce groupe arbitraire.
Ce contrat doit encore être vérifié contre le SCC et le CSI réels.

Secrets préexistants attendus, fournis par le gestionnaire de secrets de
l'environnement, jamais par des valeurs publiques Angular :

- `edupilot-ai-connections` : datasource AI, identifiants DB, URL/modèle Ollama,
  URL/jeton Runner, ID/digest/ID de clé V4, jeton administratif serveur.
- `edupilot-api-connections` : datasource/identifiants du backend cible.
- `edupilot-runner-trust` : clé publique `runner-ed25519-public.der` propre au cluster.
- `edupilot-design-signing` : propriétés configtree HMAC et anciennes clés.
- PVC RWX `edupilot-suites`, monté sur le stockage **réellement partagé** avec
  l'hôte Runner. Résultats et ressources Robot doivent aussi être persistants sur
  cet hôte ; les API de rapports existantes les servent. Un PVC arbitraire portant
  ce nom ne rend pas un volume Docker distant accessible aux pods.

Le Job `bootstrap/` initialise uniquement HMAC, sur autorisation explicite de
première installation. L'API Kubernetes élit un seul créateur via création atomique
du marqueur ; un Secret existant est validé puis réutilisé, jamais remplacé.
Marqueur présent et Secret absent : restauration obligatoire. Après le Job,
révoquer son RoleBinding (le droit `create` ne peut pas être limité à un nom par
RBAC Kubernetes). Ni RBAC de bootstrap ni Job n'appartiennent au rollout normal.
Construire/publier l'image de ce Job avec le Dockerfile dédié et la pinner par
digest avant utilisation. Conserver le marqueur avec les sauvegardes de secrets.
La rotation en cluster doit être orchestrée par le gestionnaire de secrets, avec
conservation des anciennes clés et arrêt coordonné des signataires ou déploiement
en deux phases ; pas de rotation autonome par pod.

Rendu local sans contacter le cluster, avec quatre images immuables :

```powershell
.\integration\EduPilot.ps1 -Command KubernetesPlan -Namespace edupilot-integration `
  -AiImage $AiImage -ApiImage $ApiImage -WebImage $WebImage -TestWebImage $TestWebImage
```

Ajouter `-OpenShift` pour le contexte arbitraire SCC. Les variables d'image sont
des références de registre `...@sha256:...`, pas des secrets.

**Blocages avant un déploiement partagé fonctionnel :**

1. L'adaptateur d'identité actuel est `LocalDraftSecurity`. Hors profil local il
   refuse les opérations avec `DRAFT_SECURITY_UNAVAILABLE`. Les manifestes
   activent en plus un contrôle de démarrage `SHARED_IDENTITY_PROVIDER_REQUIRED` :
   avec l'adaptateur actuel, le rollout doit échouer au lieu d'annoncer Healthy.
   Ce contrôle ne remplace pas les tests de l'authentification du futur adaptateur.
   Les manifestes
   n'activent aucun mock et n'exposent aucun Ingress. Une passerelle authentifiée
   et un adaptateur serveur d'identité/permissions restent à raccorder et tester.
   Aucun indicateur déclaratif ne remplace cette preuve ; aucun jeton global au navigateur.
2. Valider l'hôte Runner dédié, son accès au réseau cible et le partage du stockage.
   Monter le socket Docker d'un nœud Kubernetes n'est pas une solution OpenShift.
3. Le renouvellement automatique fourni ici est explicitement **local**. En cluster,
   il faudra raccorder l'orchestrateur au compte technique autorisé, sans activer
   `prepare-local` ni transférer les attestations d'un autre environnement.

Après ces prérequis, la pipeline cible doit effectuer : sauvegarde/préflight,
validation Flyway de l'image candidate (`MigrationCommand`, mode non Web,
auto-Flyway désactivé), migration sérialisée, rollout et attente des probes,
contrôle des identités/permissions, D6 et V4, puis recette IA explicite.
La commande de migration supporte `validate` (lecture seule) et `migrate` ; elle
refuse le mode Web et interdit baseline/clean. Les migrations backend gardent
leur contrôle propre. Aucun déploiement cluster, mécanisme d'identité partagé ou
renouvellement V4 en cluster n'est prétendu validé par les manifests seuls.
Le processus de migration hors Web doit désactiver le contrôle partagé avec
`--edupilot.security.shared.required=false` ; il ne fournit aucun accès HTTP.

## Vérifications et interventions restantes

Tests : `Test-EduPilotOperations.ps1` (secrets isolés),
`Test-EduPilotLifecycle.ps1` (Docker/HTTP simulés), `Test-EduPilotDev.ps1 -SelfTest`,
`python integration/test_dev_config.py`, `python integration/test_operations.py`
avec `KUSTOMIZE` pointant vers l'exécutable pour le rendu hors cluster, tests Java
et suites Angular existantes. Les fixtures de concurrence ne sont pas des preuves
de certification physique. Les tests Ollama simulés ne valident pas le modèle réel.

Restent humains : restauration d'un secret perdu, rotation décidée, examen d'une
incompatibilité/intégrité V4, approbation des migrations incompatibles, choix de
l'identité/stockage d'intégration et recette Windows/Angular/Ollama réelle.
Les manipulations de fichiers HMAC, la saisie de jeton Angular, les appels REST
successifs de renouvellement local et les démarrages manuels service par service
ne font plus partie du parcours normal fourni.

### Résultats exécutés dans le sandbox

| Vérification | Résultat final |
|---|---|
| Java : non-régression ciblée, y compris garde-fou d’identité partagé | 324 réussis, 0 échec/erreur/ignoré |
| Java : migrations, concurrence PostgreSQL et suppression | 74 réussis, 0 échec/erreur/ignoré ; bases jetables exclusivement |
| CLI du JAR AI, validation → migration → validation | 3 processus réussis, mode non Web, base PostgreSQL temporaire |
| `npm run test:unit` | 641 cas nommés réussis, 0 échec, 1 test préexistant ignoré ; script du modèle persistant également réussi |
| `npm run build` | Réussi ; avertissements de fichiers TypeScript inutilisés conservés |
| `python3 integration/test_dev_config.py` | 19 réussis |
| `KUSTOMIZE=/tmp/kustomize python3 integration/test_operations.py` | 11 réussis, dont concurrence d'initialisation et rendu Kustomize hors cluster |
| Tests statiques Lab / Runner Lab existants | 15 + 12 réussis ; aucun environnement démarré |
| `Test-EduPilotOperations.ps1` / `Test-EduPilotLifecycle.ps1` / `Test-EduPilotDev.ps1 -SelfTest` | 15 + 12 + 18 contrôles réussis sous PowerShell 7.4 Linux ; aucune certification réelle |
| `EduPilot.ps1 -Command KubernetesPlan` | Rendu réussi avec quatre digests synthétiques ; aucun accès cluster |
| Windows PowerShell 5.1, six services IT et Angular + Ollama réels | Non exécutés ici : l'IT Windows n'est pas accessible au daemon du sandbox |

Total Java : **398 tests réussis**, aucun échec, erreur ou test ignoré.

Le test Angular déjà ignoré est « Workflow Center garde l’IA par défaut et permet
le mode déterministe sans mutation automatique » (sélecteur vide, `project-a`
attendu). Il n'a pas été désactivé par cette intervention. La recette de session
réelle reste donc indispensable. Les tests ont été exécutés dans des copies
temporaires Java/Angular, sans le fichier local Spring, avec JDK 21/Maven 3.9.11
et dépendances Angular Linux ; le premier lancement Angular sur `node_modules`
Windows avait échoué sur esbuild. Le premier essai PostgreSQL Docker avait échoué
faute d'espace du daemon ; la nouvelle fixture utilise tmpfs, sans nettoyage des
volumes existants. Une vérification Mockito d'une méthode synchronisée a été
déplacée après libération du verrou de la fixture, sans réduire les assertions.

Sélections Java réellement exécutées (dans la copie temporaire) :

```text
mvn -o -f <copie-AI>/pom.xml -Dedupilot.dev.design-config=<depot>/integration/dev-design.properties -Dtest=MigrationCommandTest,SharedSecurityStartupCheckTest,LocalOperationAuthorizationTest,AdminMutationFilterTest,DeterministicSigningStartupCheckTest,LocalCatalogMaintenanceTest,DeterministicPreviewConfigurationTest,DeterministicPreviewServiceTest,DeterministicPreviewSemanticValidatorTest,LogicalDesignWorkflowTest,LocalDraftSecurityTest,CreatorProjectPermissionsTest,CertifiedCatalogEligibilityServiceTest,CertificationVerifierTest,RobotCatalogCertificationServiceTest,LocalDemoCatalogPreparationServiceTest,TestSpecificationAnalysisServiceTest,BusinessRequirementCoverageTest,BusinessToRobotMappingServiceTest,DeterministicRobotPlanAssemblerTest,RobotPlanPreviewServiceTest,RobotPlanPreviewAnalysisContractTest,RobotPlanPreviewControllerTest,DraftScenarioCreationServiceTest,CapturedOllamaRobotNameReplayTest test
mvn -o -f <copie-AI>/pom.xml -Dedupilot.deletion.scratch-port=55479 -Dtest=MigrationCommandPostgresIntegrationTest,DeletionPostgresIntegrationTest,DeletionControllerTest test
```

Le port 55479 appartenait à un serveur scratch créé puis arrêté pour ces tests ;
ne pas diriger cette suite vers une base existante. La commande globale
`git diff --check` signale une ligne vide préexistante dans
`docker-compose.p37.e2e.yml`, laissé intact ; les fichiers de cette intervention
passent le contrôle ciblé.

### ACL des secrets sous Windows PowerShell 5.1

`Protect-ITDirectory` utilise désormais `DirectoryInfo.SetAccessControl` avec une
`DirectorySecurity` dont seule la DACL est modifiée. Il ne modifie ni le
propriétaire, ni le groupe, ni la SACL. Le chemin `Set-Acl` du fournisseur
PowerShell tente une persistance plus large du descripteur, susceptible de
réclamer `SeSecurityPrivilege` pour les audits ; ce chemin est supprimé. Aucun
privilège d'audit, prise de possession ou élévation UAC n'est demandé.

Les droits explicites du répertoire restent limités à l'utilisateur courant et
SYSTEM, avec héritage aux fichiers et sous-répertoires. La DACL est relue et
contrôlée après écriture. Un utilisateur sans le droit de modifier la DACL reçoit
une erreur bloquante `SECRET_DIRECTORY_DACL_FAILED` ; le programme ne prend pas
possession du répertoire et ne remplace aucun secret. Les contenus des fichiers
existants restent intacts. Cette correction ne constitue pas une migration
récursive des ACL explicites de fichiers préexistants ; les fichiers nouvellement
créés héritent de la DACL privée du répertoire.

L'initialisation HMAC utilise le même helper, uniquement lors de sa première
création. Les clés existantes sont toujours validées sans réécriture.

Depuis une console Windows PowerShell 5.1 **non élevée**, exécuter :

```powershell
powershell.exe -NoProfile -File .\integration\Test-EduPilotWindowsSecrets.ps1
```

Cette suite refuse un autre système/runtime ou une session élevée. Elle vérifie
les DACL NTFS réelles, l'héritage des fichiers existants/nouveaux, la conservation
du propriétaire/groupe, la création/réutilisation/validation HMAC sans changement
de contenu et la propagation d'un échec de protection. Elle rejoue également
`Start`, `Update`, `Verify` et les refus de secrets manquants dans une arborescence
temporaire, avec **Docker/HTTP simulés** ; elle ne redémarre aucun environnement.
Elle ne prétend pas vérifier une SACL réelle préexistante (sa lecture nécessiterait
justement des privilèges supplémentaires).

Vérification du point d'entrée dans l'installation Windows existante, sans
redémarrage :

```powershell
.\integration\EduPilot.ps1 -Command Verify
```

Pour cette correction : 3 tests statiques ACL, 19 tests de configuration Compose,
15 contrôles de secrets et 12 contrôles de cycle de vie ont réussi dans le sandbox.
Les scripts PowerShell ont été exécutés avec PowerShell 7.4 Linux : **les API ACL
Windows et Windows PowerShell 5.1 n'ont pas pu être exécutés ici**. Les commandes
Docker/HTTP de cycle de vie étaient simulées. Aucun secret réel, service existant,
volume PostgreSQL, catalogue ou certification n'a été modifié.

Le contexte d'identité et d'autorisations Angular est décrit dans
[edupilot-security-context.md](edupilot-security-context.md). Les actions locales
utilisent les permissions serveur ; aucun jeton technique n'est saisi dans l'UI.

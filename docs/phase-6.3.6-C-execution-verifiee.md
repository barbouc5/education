# EduPilot — Validation 6.3.6-C : exécution vérifiée

Date : 23 octobre 2026 (UTC). Périmètre : développement local, filesystem et Docker isolé.
La phase D n'est pas commencée. Ce rapport constitue une demande de validation, pas une autorisation de déploiement.

## 1. Reprise et architecture effectivement implémentée

`AGENTS.md` a été lu : fichier vide. Le worktree contenait déjà les phases 6.3.2 à B et une implémentation C interrompue. Aucun reset, checkout, clean, stash, commit ou push n'a été effectué. Les changements antérieurs n'ont pas été réattribués à C ni restaurés.

Le dernier fichier ajouté, `DockerVerifiedExecutionIntegrationTest.java`, n'avait aucun rapport Surefire lors de la reprise. Il a été compilé puis exécuté. Les premiers essais ont révélé un montage de répertoire temporaire inaccessible au daemon Docker ; les tests utilisent désormais un répertoire isolé sous `target`, avec un chemin identique dans Maven et sur l'hôte. Le tmpfs est explicitement accessible à l'UID 1000. Une assertion de commande Docker a été adaptée à ce durcissement. Le test V7 isolé cible explicitement V8 ; les autres tests vérifient l'évolution jusqu'à V11. Aucun SQL de migration n'a été modifié.

Architecture :

1. `VersionedRobotExecutionService` distingue les versions possédant une provenance déterministe des versions historiques.
2. `ScenarioExecutionAdmissionService` autorise l'acteur, verrouille et revalide publication, provenance, préparation, catalogue V4 et artefact.
3. Une réservation d'exécution durable conserve l'idempotence existante. Son UUID devient aussi l'identifiant d'autorisation et l'identifiant Runner.
4. L'AI signe des métadonnées bornées. Le Runner authentifie la requête, consomme son autorisation une seule fois, puis capture les octets autorisés avant mise en file.
5. Le worker Docker ne monte aucune suite ni ressource Robot. Il reçoit uniquement le bundle privé par stdin, vérifie intégralement celui-ci, analyse les dépendances et reconstruit les fichiers dans un tmpfs neuf avant `exec robot`.
6. Les résultats terminaux et les empreintes des rapports sont scellés par un manifeste HMAC. Après redémarrage, seuls ce manifeste vérifié et des octets conformes permettent une restitution.

La transaction de publication et la reprise V11 restent inchangées. `RobotSuiteStorage` et `RobotSuitePublisher` ne sont pas modifiés par C.

## 2. Fichiers de C

Les chemins ci-dessous sont relatifs aux modules. Ils incluent le travail C repris, pas seulement les corrections de cette session.

### AI — production

Sous `src/main/java/com/scholarmba/ai/` :

- Créés : `robot/scenario/execution/ScenarioExecutionAdmissionService.java`, `robot/execution/dto/VerifiedRobotExecutionSpec.java`, `robot/execution/dto/VerifiedRobotExecutionRequest.java`, `robot/execution/client/VerifiedRequestSignature.java`.
- Modifiés : `project/security/ProjectAuthorizationService.java` (permission), `robot/scenario/preparation/DeterministicScenarioVerifier.java` (`verifyPublished`), `robot/scenario/execution/VersionedRobotExecutionService.java`, `robot/scenario/execution/VersionedRobotExecutionExceptionHandler.java`, `robot/scenario/persistence/RobotScenarioPersistenceRepository.java`.
- Modifiés : `robot/execution/client/RobotRunnerClient.java`, `robot/execution/client/RestTemplateRobotRunnerClient.java`, `robot/execution/config/RobotRunnerProperties.java`, `robot/execution/controller/RobotExecutionController.java`, `robot/execution/service/RobotExecutionService.java`.
- Configuration : `src/main/resources/application.yml` (TTL).

Certains fichiers « modifiés » sont encore non suivis par Git car ils ont été créés dans une phase précédente. Leur contenu entier n'appartient donc pas à C.

### Runner — production

Sous `src/main/java/com/scholarmba/robotrunner/` :

- Créés : `model/VerifiedExecutionRequest.java`, `model/VerifiedExecutionBundle.java`.
- Créés : `service/VerifiedRequestSignature.java`, `service/VerifiedRequestAuthorizer.java`, `service/VerifiedAuthorizationException.java`, `service/VerifiedBundleSnapshotter.java`, `service/VerifiedBundleException.java`, `service/ReportIntegrityService.java`.
- Modifiés : `config/RobotRunnerProperties.java`, `controller/RobotExecutionController.java`, `controller/RunnerExceptionHandler.java`, `docker/RobotExecutor.java`, `docker/DockerRobotExecutor.java`, `service/RobotExecutionService.java`.
- Configuration : `src/main/resources/application.yml` (limites).

### Tests et documentation

- AI : nouveaux tests `execution/service/RobotExecutionServiceTest` et `scenario/execution/ScenarioExecutionAdmissionServiceTest` ; extensions de `VersionedRobotExecutionServiceTest`, `RestTemplateRobotRunnerClientTest`, `RobotExecutionControllerTest`, `RunnerAiCryptographicInteropTest`, `preview/ScenarioPublicationPostgresIntegrationTest` ; corrections des attentes/ciblages de fixtures `FlywayV7PostgresIntegrationTest` et `FlywayV8UpgradePostgresIntegrationTest`.
- Runner : nouveaux `DockerVerifiedExecutionIntegrationTest`, `VerifiedRequestAuthorizerTest`, `VerifiedBundleSnapshotterTest`, `VerifiedRobotExecutionServiceTest`, `ReportIntegrityServiceTest` ; extensions de `DockerRobotExecutorTest`, `RobotExecutionControllerTest` et `RobotExecutionServiceTest`.
- Présent rapport.

## 3. Contrats REST et Java

Les routes publiques AI versionnées, historiques, de replay, de consultation et de rapports conservent leurs URI et leurs DTO publics. Le lancement déterministe ne reçoit aucun chemin ni empreinte fourni par le client : ces données sont reconstruites côté serveur.

Route interne additive : `POST /api/executions/verified`, réponse `202` avec le DTO Runner historique. Corps : `schemaVersion=1`, `authorizationId`, `issuedAt`, `expiresAt`, `suiteReference`, `suiteSha256`, `suiteBytes`, `resources[{relativePath,sha256}]`, `imageDigest`, `baseUrl`, `signature`. Aucun contenu Robot arbitraire n'est accepté par cet endpoint.

Réponses Runner : absence/mauvais jeton ou signature/expiration invalide → `401` ; autorisation déjà consommée → `409` ; bundle ou image non conforme → `400` ; capacité saturée → `429`. Rapport ou preuve non vérifiable → `404`, sans exposer de contenu partiel.

Java : `RobotRunnerClient.startVerified(VerifiedRobotExecutionSpec)` et `RobotExecutor.executeVerified(...)` sont additifs. Le contrat Java interne d'admission/specification transporte aussi `validUntil`, borné par l'expiration V4 moins cinq secondes ; le client signe le minimum entre cette borne et le TTL configuré. Aucune migration de contrat REST historique ni de base n'est nécessaire. L'implémentation par défaut de l'exécuteur vérifié refuse une implémentation non compatible.

Les références V11 appartiennent à l'espace `scenario-<32 caractères hexadécimaux minuscules>.robot`. Cet espace est refusé par les lancements historiques AI et Runner, même avec projet nul ou différent. Le contrôle AI consulte également les références déterministes publiées en base. Les noms historiques hors de cet espace restent acceptés ; aucune suite n'est renommée.

## 4. Admission et authentification interne

L'admission requiert `CurrentActorProvider`, `PROJECT_ACCESS` et `EXECUTE_SCENARIO`. Les recherches sont contraintes au projet ; scénario actif/non archivé, version PUBLISHED, provenance consommée, intégrité du plan et de ses traces, préparation et lien d'approbation métier, réservation V11 PUBLISHED, référence, date, taille et SHA-256 sont contrôlés. Le catalogue V4 courant doit rester éligible, avec attestation vérifiée, ressources et configuration cohérentes. L'approbation métier n'est jamais utilisée comme certification technique.

L'adaptateur d'identité existant reste fail-closed hors mock local explicitement activé sur loopback avec profil local et droits/projets explicites. C ne crée pas de fournisseur d'identité de production.

Toutes les routes Runner restent protégées par `X-Runner-Token` comparé en temps constant. La route vérifiée ajoute HMAC-SHA256 avec ce secret interne : champs UTF-8 préfixés par leur longueur, ressources triées et tous les paramètres d'autorisation inclus. L'interopérabilité AI/Runner est testée. Le réseau interne ne vaut pas autorisation.

L'autorisation doit être non expirée, de durée positive au plus égale au TTL Runner (30 s par défaut), et sa date d'émission ne peut pas dépasser l'horloge locale de plus de cinq secondes dans le futur. Un marqueur `CREATE_NEW`, écrit et synchronisé dans `.verified-authorizations/<UUID>`, empêche le rejeu concurrent et après redémarrage normal. Une autorisation consommée n'est pas réutilisable même si la capture ou la file échoue. L'expiration est revérifiée avant lancement et dans le conteneur juste avant Robot.

Le secret n'est transmis ni dans le bundle ni au conteneur Robot. Les manifests de rapports utilisent ce même secret ; rotation et stockage des secrets restent des responsabilités d'exploitation.

## 5. Bundle, TOCTOU, dépendances et image

Le bundle JSON interne contient `schemaVersion=1`, `expiresAtEpochMilli`, une entrée `suite` et une liste `resources`. Chaque entrée porte `path`, `sha256`, `byteSize`, `base64Content`. Il est privé, capturé avant mise en file, non exposé par REST, et n'est pas conservé comme fichier de travail partagé.

Limites par défaut :

| Élément | Borne |
| --- | ---: |
| Octets bruts suite + ressources | 4 194 304 |
| Ressources | 64, plus une suite |
| Profondeur | 12 composants |
| JSON sérialisé | 8 454 144 octets |
| Capture et transmission stdin | 5 secondes chacune |
| Préparation dans le conteneur | alarme de 5 secondes |
| Captures + bundles en file/exécution | `5 × maxConcurrentExecutions`, soit 10 |
| Conteneur | 1 GiB mémoire, 1,5 CPU, 256 PID |
| tmpfs d'exécution | brut maximal + 1 MiB, UID/GID 1000, mode 0700 |
| Rapport individuel restitué | 16 777 216 octets |

La mémoire Java est bornée par les tailles, le nombre de fichiers et les slots, avec plusieurs copies temporaires de sérialisation/base64 ; 4 MiB n'est pas une promesse d'empreinte heap totale de 4 MiB. La limite totale de l'exécution Docker inclut la transmission stdin ; son blocage ne peut plus retarder indéfiniment le début du timeout.

La capture ouvre chaque répertoire depuis un descripteur parent avec `SecureDirectoryStream` et `NOFOLLOW_LINKS`, puis ouvre le fichier final sans suivre de lien. Les chemins absolus, traversées, chemins non canoniques, doublons, liens de fichier ou de répertoire, fichiers non réguliers/absents, tailles et empreintes incorrectes sont refusés. Les attributs sont comparés avant/après lecture et le SHA-256 est calculé sur les octets effectivement capturés. Un filesystem sans capture sécurisée est refusé. Remplacer la suite ou les ressources après capture ne modifie pas le bundle en file. Les vérifications par chemin seules ne constituent donc pas la protection TOCTOU.

Dans le worker, toute la structure, les limites, les empreintes et les dépendances sont vérifiées avant reconstruction et exécution. Le parseur Robot de l'image analyse les imports sans exécuter les ressources : toutes les références `Resource` doivent se résoudre dans les ressources du bundle, sans recherche implicite hors bundle. Les fichiers de variables, imports dynamiques, `Evaluate` et bibliothèques externes non admises sont refusés. Les bibliothèques autorisées sont `Browser`, `BuiltIn`, `Collections`, `String`, `DateTime`, sans arguments d'import ; cela ne certifie aucun nouveau Keyword. Les ressources certifiées demeurent du code de confiance : ce contrôle de fermeture n'est pas une preuve générale d'innocuité de tout programme Robot ni de code hostile utilisant des mécanismes indirects.

La ressource réelle `common.robot` utilise Browser et des Keywords Robot intégrés ; sa copie intégrale dans un bundle a été importée avec succès dans un conteneur sans réseau. Les appels fonctionnels au navigateur/à l'application ne sont pas revendiqués comme testés par cette preuve d'import.

Le digest demandé doit être celui de la configuration certifiée et l'image doit être une référence `...@sha256:<64 hex>`, pas un tag mutable. Docker applique la référence par digest ; une configuration incorrecte est refusée avant lancement. L'image utilisée pour les tests réels est `edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f`, présente sur le poste Windows cible. Aucune image n'a été construite ou supprimée.

Le conteneur conserve UID 1000, racine read-only, capabilities supprimées, no-new-privileges, limites PID/CPU/mémoire et tmpfs noexec/nosuid. Il ne voit aucun volume de suites/ressources ni le socket Docker. En mode volume de résultats, le worker vérifié utilise `volume-subpath=<executionId>` et `/results`, pas la racine commune contenant les autres rapports et les marqueurs anti-rejeu. Cette option exige un moteur Docker compatible ; le montage par volume est testé comme contrat de commande, les exécutions Docker réelles utilisent des bind mounts isolés.

Les paquets Python/Browser et leurs binaires sont figés par l'image, pas recertifiés par C. L'application cible, DNS, services réseau, données de test et variables d'environnement autorisées (`BASE_URL`, navigateur, headless) ne sont pas figés : l'intégrité du programme exécuté n'implique pas des résultats métier reproductibles.

## 6. États, résultats et compatibilité historique

Les statuts existants sont conservés. Un échec du bootstrap vérifié (code 86) produit ERROR, jamais PASSED. Sur le chemin historique, le code 86 reste FAILED (nombre d'échecs Robot), ce qui est testé explicitement. Une exception de lancement donne ERROR ; un démarrage HTTP ambigu côté AI conserve UNKNOWN et l'UUID Runner attendu pour corréler les rapports. Une répétition idempotente ne crée pas une deuxième exécution.

Le manifeste `.edupilot-result-integrity.json` lie UUID, suite, statut terminal, dates, code de sortie et tailles/SHA-256 des rapports par HMAC. Il est écrit via fichier temporaire synchronisé puis déplacement atomique. Chaque réponse de rapport contient une copie des octets vérifiés, pas un fichier susceptible d'être remplacé après contrôle. L'AI compare aussi ces octets aux métadonnées de rapport déjà persistées et traite les insertions concurrentes.

Après redémarrage normal, le Runner peut restituer un statut terminal signé et les rapports conformes sans map mémoire. Une preuve absente/altérée ou un rapport absent, tronqué, modifié ou symbolique est refusé. PASSED provient uniquement d'une preuve signée d'un résultat de processus, jamais de la présence de `output.xml`/HTML. Un Runner qui ne connaît plus une exécution sans preuve fiable répond 404 ; le rafraîchissement AI marque l'exécution active UNKNOWN. UNKNOWN reste terminal même si un rapport est ultérieurement récupérable.

Les suites historiques autorisées conservent leur chemin de lancement et leurs statuts. Leurs nouvelles exécutions reçoivent aussi un manifeste. Les anciens fichiers sans preuve d'intégrité ne sont ni supprimés ni « régularisés » automatiquement et ne sont pas servis comme rapports vérifiés. La disponibilité de tous les rapports pré-C après redémarrage n'est donc pas garantie ; une éventuelle reprise de ces archives demanderait une décision de confiance distincte. Aucun endpoint ne signe automatiquement un ancien fichier pour le rendre fiable.

## 7. Résultats exacts des tests

Les totaux suivants proviennent des XML Surefire renouvelés par les dernières régressions complètes, pas d'un cumul des essais de correction. Aucun rapport Failsafe ni exécution Failsafe n'existe pour ces modules ; les classes `*IntegrationTest` font partie de Surefire.

| Module / sous-ensemble | Découverts | Exécutés | Réussis | Échecs | Erreurs | Ignorés |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| AI, régression complète avec interop | 500 | 500 | 500 | 0 | 0 | 0 |
| dont PostgreSQL (inclus) | 92 | 92 | 92 | 0 | 0 | 0 |
| dont interop cryptographique (inclus) | 3 | 3 | 3 | 0 | 0 | 0 |
| Runner, régression complète avec Docker | 50 | 50 | 50 | 0 | 0 | 0 |
| dont Docker réel (inclus) | 14 | 14 | 14 | 0 | 0 | 0 |

AI : 62 suites, rapports datés du 23/10/2026 entre 05:10:24 et 05:11:46 UTC. Runner : 9 suites, dernière régression relancée après la vérification du code historique 86, à partir de 05:17:46 UTC. Les rapports restent sous `<module>/target/surefire-reports/` ; les répertoires Docker isolés de diagnostic sont sous `EduPilot-robot-runner/target/verified-docker-*`.

Détail Runner : contrôleur 4 ; commande Docker 5 ; Docker réel 14 ; intégrité rapports 3 ; certification existante 6 ; service historique 4 ; capture 5 ; autorisation 3 ; service vérifié et câblage Spring 6.

Points couverts : admission valide ; version non publiée/archivée ; mauvais projet ; permission EXECUTE refusée ; V4 expirée et ressources V4 changées ; métadonnées V11 et artefact substitués ; auth Runner absente, signature invalide, autorisation expirée/trop longue/rejouée et rejeu concurrent (un seul gagnant) ; substitution suite/ressource avant et après capture ; chemins interdits et liens ; fichier absent, taille/nombre/profondeur et délai dépassés ; interruption de capture ; saturation des snapshots ; image mutable ou mauvais digest ; bundle absent/incomplet/trop gros/dupliqué/altéré ; dépendance manquante/externe/dynamique ; expiration dans le conteneur ; code 86 et panne Runner ; récupération de statut/rapports après redémarrage ; rapports absents/tronqués/altérés/liens ; UNKNOWN ; idempotence, publication concurrente et reprise V11 ; exécution historique et refus du contournement historique.

Les tests unitaires de délai/interruption ne constituent pas un essai de panne noyau, de coupure électrique ou de charge prolongée. Les tests Docker sont sans réseau ; aucun navigateur ne visite une application de travail.

Lors de la reconstruction initiale, les anciens rapports indiquaient 493 réussites AI et 1 test ignoré, plus 3 interop exécutés séparément, et 27 réussites Runner avant le nouveau test Docker. Ils ne suffisaient pas à valider le fichier interrompu. Le test V7 conditionnel, autrefois ignoré faute d'URL JDBC, a cette fois été exécuté sur une base éphémère explicitement créée.

### Commandes de validation

Maven/JDK 21 provient de l'image déjà existante `maven:3.9.11-eclipse-temurin-21` ; aucun Maven n'a été installé sur l'hôte.

Runner, depuis le module monté au même chemin absolu que l'hôte :

```sh
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock \
  -v /usr/bin/docker:/usr/bin/docker:ro \
  -v /d/dev/IA/EduPilot-project:/d/dev/IA/EduPilot-project \
  -v /d/dev/IA/EduPilot-project/.m2-cache:/root/.m2 \
  -w /d/dev/IA/EduPilot-project/EduPilot-robot-runner \
  maven:3.9.11-eclipse-temurin-21 mvn -q -Dedupilot.verified-docker=true install
```

`install` ne fait qu'alimenter le cache Maven local pour l'artefact plain d'interop ; il ne déploie rien.

AI, avec socket Docker, dépôt monté sur `/workspace`, cache Maven partagé et réseau host pour joindre le port loopback de la base V7 isolée :

```sh
mvn -q -Pinterop-tests -Dedupilot.phase635b=true \
  -Dedupilot.phase636a=true -Dedupilot.phase636b=true \
  -Dedupilot.v7.jdbc-url=jdbc:postgresql://127.0.0.1:32768/phase636c_v7 \
  -Dedupilot.v7.jdbc-user=phase636c \
  -Dedupilot.v7.jdbc-password=phase636c_test_only test
```

Le port 32768 était une allocation éphémère, non une configuration d'application. Cette base `postgres:16-alpine` a été créée pour cette exécution avec `--rm`, puis arrêtée et supprimée. Les autres bases sont des Testcontainers non réutilisables PostgreSQL 16.15 et 15.19. Les migrations V1 à V11 ont été appliquées/validées, notamment sur les parcours d'upgrade V8→V11 et V9→V11. Les logs Ollama proviennent de clients HTTP mockés : aucun serveur Ollama n'a été contacté.

## 8. Risques résiduels et limites

- Validation locale seulement. Pas de validation OpenShift/Kubernetes multi-réplicas. Les artefacts, marqueurs et rapports locaux ne sont pas distribués ; perdre le disque ou changer de nœud détruit leur disponibilité. Aucun S3 ni mécanisme distribué n'a été ajouté.
- Identité de production absente : l'adaptateur actuel refuse l'admission hors mock local sécurisé. Le HMAC Runner authentifie le service, pas directement l'utilisateur final. Secret fort, confidentialité du transport (TLS ou équivalent), isolation du socket Docker et des répertoires Runner sont indispensables en exploitation.
- Les ressources certifiées, l'image, le daemon Docker, le code AI/Runner et les auteurs autorisés du stockage restent de confiance. Le chemin historique conserve son modèle de confiance existant et n'est pas converti en exécution vérifiée.
- Les dépendances Robot statiques sont fermées sur le bundle. Cela ne transforme pas Robot/Browser en langage sûr pour du code certifié malveillant, ni ne fige les systèmes externes. Les mécanismes d'import non pris en charge sont refusés pour le chemin déterministe.
- L'autorisation reflète l'état vérifié à l'admission et expire au plus tard avec V4. Une modification/révocation administrative après admission n'est pas propagée instantanément à une autorisation déjà émise (fenêtre maximale de TTL) ; aucun canal de révocation distribué n'est revendiqué.
- Les marqueurs anti-rejeu et les manifests exigent un disque conservé. Les marqueurs ne sont pas purgés automatiquement : capacité disque à surveiller. La reprise après coupure électrique, la durabilité de tous les systèmes de fichiers et la rotation des clés ne sont pas démontrées par les tests de redémarrage normal.
- Une rotation du secret invalide les manifests anciens. Les bundles sont éphémères, non archivés comme preuve forensique complète. Les rapports signés sont disponibles seulement tant que leur stockage et la clé sont conservés.
- `SecureDirectoryStream` est requis pour la capture : un filesystem incompatible échoue fermé. Le mode `volume-subpath` exige une version Docker compatible ; seule sa construction de commande est vérifiée ici, pas un volume de travail existant.
- Les valeurs configurables de ressources doivent rester adaptées au heap et à l'hôte. Pas de benchmark de charge, de crash de JVM pendant écriture ou d'E2E applicatif navigateur dans cette validation.

## 9. État Git et protection du projet

HEAD conservé : `ed27249b` (`feat(edupilot): consolidate platform, Robot testing and AI RAG phase 6.2.10`). Worktree volontairement sale. État final : 54 chemins suivis modifiés et 93 fichiers non suivis (rapport inclus), soit 147 entrées `git status --porcelain -uall`. Un seul chemin était déjà présent dans l'index, `docs/EDUPILOT_HANDOVER_6.3.5.md` (AM) ; son état dans l'index est conservé.

Les évolutions catalogue/mapping/préparation/publication/stockage B, le modèle frontend, les documentations antérieures et `img.png` à `img_3.png` étaient présents à la reprise. Ils ont été préservés. Les migrations V9–V11 étaient déjà non suivies ; leur présence n'est pas une création C. Aucun diff des migrations suivies ni de `EduPilot-web/e2e/resources` ; aucun changement de ressource certifiée. Empreinte de `common.robot` : `1f2e1bba876849dd8905cef2cc4748bf25e795e737d44586685836fe1203a9c8`.

`git diff --check` réussit (avertissements CRLF/LF sur des fichiers déjà concernés, sans erreur de whitespace). Aucun fichier Git restauré, aucune image supprimée, aucun conteneur/volume de travail touché. Seuls les conteneurs et données éphémères de test ont été supprimés ; leurs données de test jetables ne sont pas conservées. Les résultats générés sous `target` et le cache Maven ne sont pas ajoutés à Git. Aucun commit, push, déploiement, intégration S3 ou appel Ollama réel.

## 10. Recommandation et arrêt

GO pour soumettre C à validation en développement local : les deux régressions sont vertes et les garanties du chemin vérifié sont exercées. GO conditionnel pour autoriser ensuite une phase D de développement seulement après validation explicite de ce rapport et acceptation des limites ci-dessus. NO-GO pour une mise en production ou une prétention de compatibilité OpenShift multi-réplicas sur cette seule preuve.

Aucun travail D n'a été engagé. Attendre la validation utilisateur avant toute suite.

# EduPilot — 6.3.6-B : publication durable

22 octobre 2026. Implémentation et reprise de validation limitées à 6.3.6-B. **Validation PostgreSQL/V11 réussie hors sandbox : 85 tests PostgreSQL réussis, dont les 28 nouveaux cas. NO-GO pour 6.3.6-C tant que le stockage partagé cible reste non qualifié.**

## 1. Architecture retenue

Le flux conserve RobotScenarioManagementService.publish() et RobotSuitePublisher. La branche déterministe est choisie par la provenance persistée, avant tout retour d'une version déjà publiée ; robot_source ne détermine jamais la provenance.

ScenarioPublicationService orchestre le publisher existant avec une opération PostgreSQL unique par version. Sa réservation immuable conserve UUID stable, projet/scénario/version, acteur/origine, empreinte de commande, empreinte métier, empreinte de l'audit de préparation, SHA-256 source, taille UTF-8, destination et date.

Le parcours est :

1. Transaction courte : autorisation, vérification complète et réservation ou récupération de l'opération `RESERVED`.
2. Hors transaction PostgreSQL : écriture ou récupération du fichier exact avec `publishStable()`, puis vérification des octets.
3. Transaction courte : nouvelle vérification complète et passage à `ARTIFACT_READY`.
4. Hors transaction PostgreSQL : seconde vérification du fichier.
5. Transaction finale : nouvelle vérification complète, contrôle V4 courant et passage de l'opération et de la version à `PUBLISHED` dans le même commit.
6. Retour de la version et de sa date persistées.

Ordre des verrous : projet → ressources actives triées → scénario → version → provenance/preview → audits. Les transitions d'opération viennent après ces contrôles. Les transactions courtes utilisent `REQUIRES_NEW` ; la façade suspend une transaction appelante avec `NOT_SUPPORTED`. Un appel Java direct contournant Spring avec une transaction active est refusé avant toute écriture.

Les contrôles réutilisent DeterministicScenarioVerifier et PreviewValidationService : rattachement des identifiants, projet/scénario actifs, version DRAFT, provenance et preview consommé, intégrité du plan, reconstruction mapping/assemblage/traces, versions catalogue/registre/ruleset et V4 courante. La validation métier doit couvrir le contenu courant. L'audit de préparation doit être intègre et cohérent avec ses identifiants, commande, générateur, hash de certification, contenu métier, source régénérée et octets UTF-8 stockés.

## 2. Publisher et hypothèses de stockage

Le publisher initial supposait qu'un nom libre le resterait entre sa recherche et le déplacement. Son `synchronized` protégeait seulement un objet Java. `ATOMIC_MOVE` peut remplacer une destination sur certains systèmes. Une répétition pouvait choisir un autre suffixe.

L'extension `publishStable(GeneratedRobotScenario)` utilise `scenario-<UUID version sans tirets>.robot`. Tous les chemins d'écriture du publisher, historiques compris, acquièrent un verrou JVM commun puis un verrou `FileChannel` sur `.edupilot-publication.lock` dans le stockage partagé. Le verrou système est libéré à la fermeture du processus, y compris après incident. Son fichier reste présent : ne pas le supprimer pendant le fonctionnement.

Le temporaire est créé dans le répertoire cible, écrit en UTF-8, rendu lisible et forcé sur disque, puis déplacé atomiquement. Aucun déplacement non atomique de secours. Un fichier présent est réutilisé uniquement si ses octets et ses permissions sont conformes. Un contenu différent, lien ou fichier non conforme provoque un conflit sans remplacement ni autre suffixe. Les comparaisons ne normalisent pas les fins de ligne.

Les protections historiques de noms/chemins, liens, permissions, nettoyage des temporaires de l'appel et déplacement atomique sont conservées. Le flux historique garde la recherche de noms libres avec suffixes.

Hypothèses : toutes les instances partagent le même stockage, appliquent ce protocole et peuvent ouvrir le même verrou ; le stockage respecte les verrous `FileChannel` et les déplacements atomiques. Les anciens writers ou écritures externes ne respectant pas ce verrou ne sont pas couverts. Le verrou global sérialise les écritures physiques sans transaction PostgreSQL pendant l'attente ou l'I/O.

## 3. Migration

Seule migration ajoutée : `V11__add_durable_robot_publication.sql`. V1 à V10 restent identiques à leurs empreintes initiales.

V11 crée `test_robot_publication_operation` : unicité par version, clés étrangères préparation/provenance/scénario, états fermés, réservation JSON et hash. Un trigger interdit suppression, réécriture de réservation et transitions non monotones. Seules transitions autorisées : `RESERVED → ARTIFACT_READY → PUBLISHED`.

Les contraintes différées lient au commit opération et version : projet, scénario, référence de suite, hash source et date identiques. Une version déterministe ne peut être publiée sans opération finalisée, ni une opération finalisée avec une version DRAFT. Les versions historiques sans provenance ne nécessitent pas d'opération V11. Aucune donnée historique n'est réécrite.

**V11 validée sur PostgreSQL 16.15 éphémère (`postgres:16-alpine`, Testcontainers 1.21.4).** Le test de publication applique V1 à V9, insère deux versions historiques (avec et sans source), puis applique V10 et V11. Il vérifie les 11 migrations réussies et la conservation des sources historiques. Les autres classes exercent aussi l'installation complète et la montée V8 vers V11. Les contraintes différées refusent une publication déterministe sans opération finalisée ; les tests vérifient aussi les audits immuables et le rollback conjoint opération/version. Aucun changement SQL n'a été nécessaire.

## 4. Contrats Java et REST

Nouveaux contrats : `PublicationContracts.Reservation`, `Operation`, `State`, `ScenarioPublicationRepository`, `ScenarioPublicationService.publish()/inspect()` et `RobotSuiteContentConflictException`. `RobotSuitePublisher.publishStable()` étend le publisher existant. Spring injecte le service déterministe dans RobotScenarioManagementService ; son constructeur historique reste disponible pour les consommateurs historiques.

Préfixe REST : `/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}`.

| Méthode | Route | Contrat |
|---|---|---|
| POST | `/publish` | Route historique sans corps ; publication explicite ou reprise. Réponse historique de version, HTTP 200. |
| GET | `/publication-operation` | Inspection seule : réservation, UUID, état, date finale. HTTP 404 si aucune opération. |

La version est la clé naturelle d'idempotence de cet endpoint sans paramètres métier. Aucun nouvel idempotencyKey client. L'empreinte de commande couvre projet/scénario/version et acteur/origine. Une répétition incompatible produit `PUBLICATION_IDEMPOTENCY_CONFLICT` (409).

CurrentActorProvider et ProjectAuthorizationService sont réutilisés. Publier exige `PROJECT_ACCESS` et la nouvelle permission explicite `PUBLISH_SCENARIO`, y compris pour répéter un résultat publié. L'inspection exige `PROJECT_ACCESS`. CREATE_DRAFT et PREPARE_ROBOT_SOURCE ne donnent pas le droit de publier. Le mock reste strictement local et désactivé par défaut ; aucune configuration d'activation n'est modifiée. AdminMutationFilter reste requis sur le POST.

Les corps fournis au POST et headers d'identité client sont refusés. Aucun plan, certificat, acteur ou source Robot d'Angular ne fait autorité.

`PUBLICATION_ARTIFACT_CONFLICT` (409) signale un fichier incompatible ; `PUBLICATION_RECOVERABLE` (503), un échec physique récupérable. Les erreurs de validation/catalogue/permissions gardent leurs codes métier. Une erreur SQL peut rendre une erreur HTTP sans perdre la réservation : inspecter puis reprendre explicitement reste le protocole après réponse incertaine.

## 5. Incidents, idempotence et reprise

| Incident | État durable et reprise |
|---|---|
| Avant réservation ou rollback de réservation | Aucune opération/publication ; refaire la demande explicite. |
| Après réservation, avant écriture | RESERVED ; même POST, même UUID, nouveaux contrôles. |
| Pendant écriture temporaire | RESERVED ; aucune suite finale partielle. Un crash de processus peut laisser un temporaire orphelin. |
| Après déplacement, avant contrôle PostgreSQL | RESERVED et fichier exact ; réutilisation après vérification, sans fausse publication. |
| Après ARTIFACT_READY | Fichier vérifié, version encore DRAFT ; nouveaux contrôles avant finalisation. |
| Pendant finalisation ou rollback | Opération et version ne sont jamais finalisées séparément ; reprise sur le même UUID. |
| Commit réussi, réponse HTTP perdue | Même version/date publiées après autorisation et vérification du fichier. |

Aucune reprise automatique, boucle de relance ou publication après préparation. Une réservation ou un fichier seul n'est jamais considéré publié. Si V4 expire avant finalisation, l'opération attend : une certification éventuelle doit être déclenchée explicitement par le mécanisme existant, puis le POST peut être repris. Aucun renouvellement V4 n'est appelé ici.

Une répétition après finalisation ne réclame pas une nouvelle V4 : elle restitue un résultat historique immuable, après les contrôles d'identité/permission et de rattachement. Un fichier manquant/altéré après finalisation est signalé sans régénération silencieuse. Un acteur différent ne peut reprendre une réservation incompatible ; aucun transfert automatique n'est implémenté.

## 6. Tests : résultats exacts

Compilation Java 21 et compilation de tous les tests réussies. Relance finale complète après correction de fixture : **350 tests recensés, 346 réussis, 0 échec, 0 erreur, 4 ignorés**, dans 27 classes ; commande Maven terminée avec le code 0. Sous-ensemble hors PostgreSQL : **265 tests recensés, 261 réussis, 0 échec, 0 erreur, 4 ignorés**, dans 21 classes.

Les quatre ignorés du publisher concernent deux contrôles de permissions POSIX et deux contrôles de liens symboliques indisponibles dans cet environnement Windows. Ils ne sont pas comptés comme réussis.

| Classe | Tests | Échecs | Erreurs | Ignorés |
|---|---:|---:|---:|---:|
| ScenarioPublicationServiceTest | 16 | 0 | 0 | 0 |
| RobotSuitePublisherTest | 17 | 0 | 0 | 4 |
| ScenarioPreparationServiceTest | 23 | 0 | 0 | 0 |
| LocalDraftSecurityTest | 17 | 0 | 0 | 0 |
| AdminMutationFilterTest | 2 | 0 | 0 | 0 |
| RobotScenarioManagementServiceTest | 6 | 0 | 0 | 0 |
| RobotRunnerContextTest | 1 | 0 | 0 | 0 |
| RobotPlanPreviewServiceTest | 6 | 0 | 0 | 0 |
| RobotPlanPreviewControllerTest | 5 | 0 | 0 | 0 |
| DraftScenarioCreationServiceTest | 21 | 0 | 0 | 0 |
| TestSpecificationAnalysisServiceTest | 30 | 0 | 0 | 0 |
| TestSpecificationResponseSerializationTest | 4 | 0 | 0 | 0 |
| DeterministicRobotPlanAssemblerTest | 11 | 0 | 0 | 0 |
| CertifiedCatalogEligibilityServiceTest | 13 | 0 | 0 | 0 |
| RobotScenarioControllerTest | 13 | 0 | 0 | 0 |
| RobotScenarioGenerationServiceTest | 16 | 0 | 0 | 0 |
| BusinessToRobotMappingServiceTest | 13 | 0 | 0 | 0 |
| BusinessUnderstandingValidatorTest | 25 | 0 | 0 | 0 |
| RobotCapabilityRegistryTest | 4 | 0 | 0 | 0 |
| ProjectRobotCatalogServiceTest | 10 | 0 | 0 | 0 |
| RobotPlanValidatorTest | 12 | 0 | 0 | 0 |

Les tests de publication hors Docker utilisent les vrais générateur, publisher et vérificateur avec des repositories simulés. Ils couvrent octets exacts, reprise avant/après écriture, preuves/permissions, recontrôle V4 après écriture, conflits, absence de transaction pendant l'I/O et routes REST. La concurrence physique est exercée entre objets Java distincts et entre deux JVM séparées. Les appels Ollama des tests de régression sont simulés.

ScenarioPublicationPostgresIntegrationTest exécute **28 cas réussis** avec un PostgreSQLContainer neuf `postgres:16-alpine`, sans réutilisation ni URL applicative. Les preuves V4 sont synthétiques, signées par une clé Ed25519 éphémère. Couverture exécutée : succès, réservation/rollback, écriture/récupération, finalisation/rollback, réponse perdue, concurrence de deux services utilisant le même répertoire temporaire local, collisions, V4 expirée/invalide, catalogue/registre/ruleset/provenance altérés, validation obsolète, source/hash/plan altérés, archivage pendant l'I/O, audits immuables, contraintes différées, endpoints et historique. Les compteurs certification/exécution vérifient l'absence de déclenchement automatique.

Le blocage Docker initial a été levé par autorisations ponctuelles hors sandbox : Docker Engine 29.8.1, API 1.56. Chaque commande utilisant Docker a demandé cette autorisation. Les bases utilisées proviennent exclusivement de `POSTGRES.getJdbcUrl()` ; aucune base PostgreSQL existante du projet n'a été utilisée. Testcontainers gère uniquement ses conteneurs éphémères PostgreSQL et son auxiliaire Ryuk.

| Classe PostgreSQL — relance finale | Tests réussis | Échecs | Erreurs | Ignorés |
|---|---:|---:|---:|---:|
| ScenarioPublicationPostgresIntegrationTest | 28 | 0 | 0 | 0 |
| ScenarioPreparationPostgresIntegrationTest | 15 | 0 | 0 | 0 |
| CertifiedPreviewPostgresIntegrationTest | 21 | 0 | 0 | 0 |
| PreviewPostgresIntegrationTest | 5 | 0 | 0 | 0 |
| CertificationRepositoryPostgresIntegrationTest | 5 | 0 | 0 | 0 |
| RobotScenarioPersistenceRepositoryPostgresIntegrationTest | 11 | 0 | 0 | 0 |
| **Total PostgreSQL** | **85** | **0** | **0** | **0** |

La première exécution de cette reprise comptait 85 tests, 84 réussis et une erreur dans `CertifiedPreviewPostgresIntegrationTest.historicalRestReadsAndSourceFreePublicationRefusalUseRealDatabase` : `Service de publication non configure`. Cette fixture construisait manuellement le service de gestion sans injecter la publication déterministe ajoutée en B. Correction limitée au test : injection du vrai service de publication avec conseil transactionnel Spring et repositories PostgreSQL ; ajout d'une version historique sans provenance ni source, toujours refusée en 422 `SCENARIO_DRAFT_SOURCE_NOT_GENERATED` ; vérification distincte du DRAFT déterministe non préparé, refusé en 409 `SOURCE_PREPARATION_REQUIRED`. Les générateurs/publisher sentinelles interdisent une génération ou publication historique inattendue. Aucun changement du code de production, de configuration ou des migrations pendant cette reprise.

Les 28 nouveaux cas réussissaient déjà lors de la première exécution. Après correction, les six classes PostgreSQL et les 21 classes hors PostgreSQL ont été relancées ensemble avec succès. Les XML Surefire de `EduPilot-ai/target/surefire-reports/TEST-*.xml` constituent les résultats détaillés locaux de cette relance.

Concurrence et reprise : quatre appels concurrents sur deux services convergent vers une seule opération et un seul fichier ; les publishers distincts et deux JVM exercent le verrou physique sur stockage local. Les incidents avant/après écriture sont simulés par exceptions ; les rollbacks réels PostgreSQL aux étapes réservation, disponibilité et finalisation permettent une reprise explicite avec la même réservation. La perte de réponse conserve le résultat/date après expiration V4. L'archivage pendant l'I/O empêche la finalisation tout en conservant le fichier. Ces essais ne simulent pas une coupure électrique, ni un arrêt brutal de PostgreSQL ; le conteneur Testcontainers utilise `fsync=off`.

Commande finale exécutée depuis EduPilot-ai :

```powershell
mvn -o -q "-Dtest=ScenarioPublicationServiceTest,RobotSuitePublisherTest,ScenarioPreparationServiceTest,LocalDraftSecurityTest,AdminMutationFilterTest,RobotScenarioManagementServiceTest,RobotRunnerContextTest,RobotPlanPreviewServiceTest,RobotPlanPreviewControllerTest,DraftScenarioCreationServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,DeterministicRobotPlanAssemblerTest,CertifiedCatalogEligibilityServiceTest,RobotScenarioControllerTest,RobotScenarioGenerationServiceTest,BusinessToRobotMappingServiceTest,BusinessUnderstandingValidatorTest,RobotCapabilityRegistryTest,ProjectRobotCatalogServiceTest,RobotPlanValidatorTest" test
```

Commande PostgreSQL exécutée pendant cette reprise, exclusivement sur Testcontainers :

```powershell
mvn -o -q "-Dedupilot.phase636b=true" "-Dedupilot.phase636a=true" "-Dedupilot.phase635b=true" "-Dtest=ScenarioPublicationPostgresIntegrationTest,ScenarioPreparationPostgresIntegrationTest,CertifiedPreviewPostgresIntegrationTest,PreviewPostgresIntegrationTest,CertificationRepositoryPostgresIntegrationTest,RobotScenarioPersistenceRepositoryPostgresIntegrationTest" test
```

La relance finale emploie les mêmes trois propriétés et un unique `-Dtest` réunissant ces six classes et les 21 classes de la commande hors PostgreSQL ci-dessus, depuis `EduPilot-ai`, hors sandbox avec autorisation ponctuelle.

## 7. Fichiers créés et modifiés

9 fichiers créés :

- EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/publication/PublicationContracts.java
- EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/publication/ScenarioPublicationRepository.java
- EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/publication/ScenarioPublicationService.java
- EduPilot-ai/src/main/java/com/scholarmba/ai/robot/scenario/publication/ScenarioPublicationController.java
- EduPilot-ai/src/main/java/com/scholarmba/ai/robot/exception/RobotSuiteContentConflictException.java
- EduPilot-ai/src/main/resources/db/test-platform/V11__add_durable_robot_publication.sql
- EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/ScenarioPublicationServiceTest.java
- EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/ScenarioPublicationPostgresIntegrationTest.java
- docs/phase-6.3.6-B-publication-durable.md

13 fichiers existants adaptés, comparés à leurs empreintes au début de cette session :

- project/security/ProjectAuthorizationService.java : permission distincte.
- robot/scenario/service/RobotScenarioManagementService.java : routage déterministe et injection.
- robot/scenario/controller/RobotScenarioManagementController.java : maintien du POST, refus des corps/identités client.
- robot/scenario/controller/RobotScenarioManagementExceptionHandler.java : erreurs de publication.
- robot/scenario/preparation/DeterministicScenarioVerifier.java : protocole de verrouillage commun.
- robot/scenario/preparation/ScenarioBusinessValidationService.java : contrôle d'audit réutilisable.
- robot/scenario/preparation/ScenarioPreparationController.java : refus des identités client réutilisable.
- robot/scenario/preparation/ScenarioPreparationExceptionHandler.java : erreurs d'inspection.
- robot/service/RobotSuitePublisher.java : destination stable, verrou interprocessus, octets exacts et force du temporaire.
- tests robot/service/RobotSuitePublisherTest.java : six nouveaux cas physiques.
- tests robot/preview/LocalDraftSecurityTest.java : permission distincte.
- tests robot/preview/CertifiedPreviewPostgresIntegrationTest.java : compteur V11.
- tests robot/preview/ScenarioPreparationPostgresIntegrationTest.java : compteurs V11 et absence de publication implicite.

Les chemins Java de production sont relatifs à EduPilot-ai/src/main/java/com/scholarmba/ai/ ; les tests à EduPilot-ai/src/test/java/com/scholarmba/ai/.

## 8. Compatibilité historique et périmètre

Les DRAFT historiques avec source gardent leur générateur, publisher, suffixes et réponse REST. Aucune provenance ne leur est inventée. Les versions sans provenance n'exigent pas d'opération V11. L'immuabilité des versions publiées reste assurée par les triggers existants, non modifiés. Les endpoints et réponses existants sont conservés ; `/publish` est explicitement sans corps.

Aucune modification Angular supplémentaire, du Runner ou des ressources Robot certifiées. Aucune exécution, certification ou publication automatique. Aucun appel Ollama réel, déploiement, commit ou push. Aucune phase 6.3.6-C/D commencée.

## 9. État Git final

Reprise de validation du 22 octobre : **les 97 entrées de départ sont conservées à l'identique : 26 M, 1 AM, 70 non suivies**. Comparaison du statut détaillé avant/après sans différence ; empreinte SHA-256 de l'index identique. La comparaison des 598 fichiers de référence ne relève que deux changements pendant cette reprise :

- `EduPilot-ai/src/test/java/com/scholarmba/ai/robot/preview/CertifiedPreviewPostgresIntegrationTest.java` : correction de fixture et vérification séparée des refus historique/déterministe.
- `docs/phase-6.3.6-B-publication-durable.md` : présent rapport.

Les quatre images `img.png`, `img_1.png`, `img_2.png`, `img_3.png` conservent leurs empreintes initiales. Toutes les migrations V1 à V11, tous les fichiers de production, le Runner et les ressources certifiées sont inchangés depuis le début de cette reprise. `git diff --check` réussit. Aucun ajout à l'index, commit, push ou déploiement.

L'inspection Docker en lecture seule retrouve les six conteneurs préexistants avec les mêmes identifiants (`cd15df4c2474`, `5ae2e07d0a01`, `fa8b745f6b7a`, `d7e8df1ad978`, `bd77769a3b8e`, `598770a4cf4b`), actifs, avec zéro redémarrage et dates de démarrage antérieures à la validation. Aucun arrêt, suppression ou recréation de ces conteneurs ; aucune suppression de volume/réseau, aucun nettoyage global. Seuls les conteneurs éphémères de Testcontainers sont créés puis retirés par son cycle de vie.

Historique de l'implémentation B avant cette reprise :

Les 85 entrées initiales sont conservées, sans suppression ni changement de l'index. État final contrôlé : **97 entrées : 26 M, 1 AM, 70 non suivies**. Les trois nouvelles entrées M concernent le controller de gestion, le publisher et son test, initialement propres. Les neuf nouveaux fichiers restent non suivis.

La comparaison SHA-256 de tous les fichiers initiaux ne relève que les 13 adaptations listées. Les quatre images img.png, img_1.png, img_2.png et img_3.png sont identiques. Anciens documents, migrations V1 à V10, Runner et ressources certifiées inchangés. `git diff --check` réussit.

## 10. Risques, limites et recommandation

La validation PostgreSQL/V11 est réussie. Réexercer les quatre contrôles POSIX/liens ignorés sur un hôte compatible et qualifier le protocole sur le stockage partagé cible. Les tests entre JVM utilisent le stockage local Windows, pas le volume cible ni un montage réseau de production.

L'inspection Docker en lecture seule confirme le volume existant `edupilot-it-suites`, monté dans l'AI à `/robot-suites` et dans le Runner à `/robot/e2e/tests`. `ROBOT_TESTS_DIRECTORY` n'est pas défini dans l'environnement PowerShell et `/robot-suites` n'y existe pas. Le stockage cible est présent dans Docker, mais indisponible comme chemin de test direct pour cette batterie Java Windows. Aucun montage ni écriture de qualification n'a été effectué sur ce volume existant ; sa présence et son partage ne prouvent pas ses garanties de publication.

| Garantie | Résultat sur répertoire temporaire local | Stockage partagé cible |
|---|---|---|
| Destination stable et unique | Même UUID/version, un fichier et une opération malgré répétitions/concurrence | À confirmer avec plusieurs instances sur le volume cible |
| Écriture atomique | Déplacement atomique exercé ; absence de secours si non supporté | Sémantique effective du déplacement à qualifier |
| Verrouillage entre instances | Publishers distincts, concurrence SQL et deux JVM testés | `FileChannel.lock()` à vérifier entre processus sur le volume cible |
| Collisions | Contenu incompatible refusé sans remplacement ; suffixes historiques conservés | À reproduire sur le volume cible |
| Reprise après interruption | Exceptions avant/après écriture, rollbacks SQL et réponse perdue testés | Arrêt brutal de processus et reprise sur le volume cible à qualifier |
| Intégrité SHA-256 | Source/empreinte altérées refusées, octets UTF-8 exacts vérifiés | Intégrité après interruption et relecture inter-instance à confirmer |

La durabilité vise les incidents de processus et transactions PostgreSQL ; aucune résistance supplémentaire à une panne électrique de tout le stockage n'est démontrée. Aucun fsync du répertoire parent n'est ajouté. Les temporaires abandonnés lors d'un arrêt brutal ne sont pas nettoyés automatiquement. Un artefact dont le scénario devient archivé reste conservé sans être publié. Aucun nettoyage d'orphelins ni transfert d'acteur ajouté.

SHA-256 protège l'intégrité applicative, sans signature contre un administrateur pouvant réécrire données/empreintes. Authentification réelle et RBAC restent hors périmètre, comme en 6.3.6-A.

**NO-GO pour 6.3.6-C à ce stade**, malgré la levée du blocage PostgreSQL/V11 : les garanties du stockage partagé cible restent non qualifiées et les quatre contrôles POSIX/liens restent ignorés sous Windows. Aucun démarrage de C ou D ; toute suite attend la validation explicite de l'utilisateur.

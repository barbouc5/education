# EduPilot — 6.3.6-B : abstraction du stockage des suites Robot

Date : 22 octobre 2026. Cette évolution reste dans le périmètre de 6.3.6-B. Elle
n'installe aucun service objet, n'ajoute aucun SDK S3 et ne modifie ni le Runner,
ni les migrations V1 à V11.

## Décision et portée

L'état initial ne comportait pas d'abstraction de stockage. Les services de
publication, de génération historique, de gestion des versions et de contrôle
avant exécution dépendaient directement de `RobotSuitePublisher`. Son reçu
exposait également un `java.nio.file.Path` absolu.

La refactorisation est limitée et ne change pas le protocole métier :

- `RobotSuiteStorage` est le port injecté dans les quatre services métier ;
- `RobotSuitePublisher` reste l'unique implémentation et constitue l'adaptateur
  filesystem ;
- le reçu `PublishedRobotSuite` contient seulement la référence opaque de
  l'artefact, son SHA-256 et sa taille ; il n'expose plus de chemin ;
- les choix de suffixe historiques, les fichiers temporaires, le verrou JVM,
  le verrou `FileChannel`, les permissions et le déplacement `ATOMIC_MOVE`
  restent privés à l'adaptateur filesystem ;
- `publishStable()` conserve la réutilisation du même artefact uniquement si
  les octets UTF-8 sont identiques. Le reçu est en plus contrôlé contre la
  réservation V11 avant toute transition vers `ARTIFACT_READY`.

Le nom `fileName` du JSON V11 n'est pas renommé : il est désormais interprété
par les services comme une référence opaque d'artefact. Le renommage de ce
champ casserait l'empreinte de la réservation et les contraintes SQL V11. Le
reçu offre `artifactReference()` et conserve `fileName()` comme accesseur de
compatibilité interne.

## Publication durable et reprise inchangées

Les frontières transactionnelles restent exactement celles de 6.3.6-B :

1. réservation PostgreSQL `RESERVED` dans une transaction courte ;
2. écriture ou récupération de l'artefact hors transaction ;
3. contrôle du reçu et relecture physique, puis transition transactionnelle
   vers `ARTIFACT_READY` ;
4. seconde relecture hors transaction ;
5. recontrôle V4 et finalisation atomique de l'opération et de la version vers
   `PUBLISHED`.

Les états `RESERVED`, `ARTIFACT_READY` et `PUBLISHED`, l'UUID d'opération, la
référence stable `scenario-<UUID version sans tirets>.robot`, le SHA-256, la
taille UTF-8 et les empreintes métier/préparation sont conservés. Une reprise
explicite utilise donc toujours la même réservation et le même identifiant.
Aucune migration ou réécriture de données historiques n'est nécessaire.

Une future implémentation objet devra reproduire ces propriétés au niveau du
port : création conditionnelle ou comparaison exacte pour la référence stable,
lecture cohérente pour les deux contrôles, reçu portant référence/SHA-256/taille
et conflit sans remplacement d'un contenu différent. Ce contrat ne préjuge ni
d'un fournisseur ni d'une API S3.

## Limites du stockage local en OpenShift/Kubernetes multi-instance

Le port rend la publication métier remplaçable, mais ne rend pas le filesystem
local distribué :

- un volume éphémère ou local à chaque Pod produit des vues divergentes ; une
  opération peut être `PUBLISHED` en base alors qu'un autre Pod ne voit pas le
  fichier ;
- le verrou JVM ne coordonne que les threads d'un processus et le verrou
  `FileChannel` ne coordonne plusieurs Pods que si tous montent réellement le
  même filesystem et si celui-ci garantit les verrous interprocessus ;
- un PVC `ReadWriteOnce` ne convient pas à plusieurs Pods placés sur des nœuds
  différents. Un volume `ReadWriteMany` reste à qualifier pour les verrous,
  `ATOMIC_MOVE`, la visibilité après renommage, les permissions et les
  interruptions ;
- la perte ou le remplacement d'un Pod utilisant un stockage local peut faire
  disparaître suites et temporaires alors que PostgreSQL conserve V11 ;
- aucun `fsync` du répertoire parent, nettoyage automatique des temporaires
  après arrêt brutal, collecte d'orphelins ou réplication n'est ajouté ;
- les fichiers existants, images, conteneurs et volumes Compose ne sont pas
  modifiés par cette refactorisation.

En conséquence, plusieurs replicas du backend ne sont sûrs aujourd'hui que si
leurs écritures et lectures utilisent un montage partagé unique dont les
garanties ont été qualifiées. Le stockage local par Pod est un **NO-GO** pour
une publication multi-instance.

## Dépendances physiques du Runner à traiter ultérieurement

Le Runner n'est pas modifié ici. Les points de couplage identifiés pour une
phase ultérieure sont :

- le client AI transmet seulement la référence de suite dans le champ `suite` ;
- `RobotExecutionService.validateSuite()` construit
  `e2eDirectory/tests/<suite>` et exige immédiatement un fichier régulier ;
- `DockerRobotExecutor` monte le répertoire de tests, ou le volume Docker nommé
  `ROBOT_SUITES_VOLUME`, en lecture seule dans `/tests/specs` ;
- la commande Robot reçoit un chemin `/tests/specs/<suite>` ;
- Compose partage actuellement le volume `edupilot-robot-suites` entre AI et
  Runner sous deux chemins différents.

Un stockage objet futur exigera donc un mécanisme Runner distinct (par exemple
matérialisation contrôlée dans un workspace d'exécution, avec vérification du
SHA-256), ou un contrat de récupération d'artefact. Ce travail appartient à
6.3.6-C et n'est ni conçu ni commencé dans cette évolution. Le stockage des
rapports d'exécution reste également hors périmètre.

## Validation

Validation exécutée le 22 octobre 2026 avec Java 21 et Maven 3.9.11 dans
l'image Maven locale, le poste ne fournissant pas de commande `mvn` :

- compilation de la production : réussie ;
- 23 classes hors PostgreSQL : **288 tests réussis**, 0 échec, 0 erreur,
  0 ignoré ;
- 6 classes d'intégration PostgreSQL : **85 tests réussis**, 0 échec,
  0 erreur, 0 ignoré ;
- total ciblé : **373 tests réussis** ;
- PostgreSQL 16.15 éphémère via Testcontainers : V1 à V11 appliquées avec
  succès, y compris les montées historiques V8/V9 vers V11 ;
- `git diff --check` : réussi (les avertissements de conversion CRLF déjà
  présents ne sont pas des erreurs de whitespace).

La couverture inclut le publisher filesystem, les permissions et liens POSIX,
le port sans `Path`, la publication, la concurrence entre objets et JVM,
l'idempotence, les reprises avant/après écriture, les rollbacks aux trois
étapes V11, la perte de réponse, le recontrôle V4 et les scénarios historiques.
Les tests n'installent ni n'émulent S3. Ils utilisent uniquement des
répertoires temporaires et des PostgreSQL Testcontainers éphémères.

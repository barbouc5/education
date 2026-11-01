# P3.7 — Séparation de la révision administrative du projet et du catalogue Robot

## Incident confirmé

Le 29 octobre 2026 à 13:22:21 UTC, un PUT du projet a réussi. L'ancien
`TestProjectRepository.update` incrémentait `configuration_version` même pour
une sauvegarde générale identique, un nom ou une description. P3.7 est passé de
4 à 5 ; validation, attestation et publication V1 sont restées liées à 4.
L'admission D6 a ensuite refusé cette incohérence, correctement sur le fond.
Le correctif HTTP 409 de cette exception a été réalisé séparément.

## Contrat implémenté

- `configurationVersion` reste l'identité technique du catalogue : mutations
  techniques, validation, provenance, attestations et publication continuent à
  l'utiliser. Aucun changement de ces contrats ni des contrôles de confiance.
- `projectRevision` est le verrou optimiste des sauvegardes générales : nom,
  description, type d'application et activation du projet. Le type d'application
  n'est actuellement pas utilisé dans le contenu Robot. Le contrôle dynamique
  d'un projet actif reste obligatoire à l'admission.
- GET des projets expose les DEUX compteurs.
- PUT du projet attend `projectRevision`. Une révision absente est refusée
  (`409 PROJECT_CONFIGURATION_INVALID`, message de rechargement), une valeur
  non positive est refusée par validation HTTP (`400 PROJECT_DATA_INVALID`),
  une révision obsolète retourne `409 PROJECT_REVISION_CONFLICT`.
- Aucun repli depuis `configurationVersion` : une ancienne requête ne peut pas
  valider accidentellement une sauvegarde administrative.
- La mise à jour atomique fait `project_revision = project_revision + 1` avec
  `WHERE id = ? AND project_revision = ?`. Même une sauvegarde identique avance
  cette révision et rend les anciennes sauvegardes obsolètes.
- Une création reçoit la révision initiale serveur 1, indépendamment du corps
  envoyé. Les valeurs techniques ne sont pas modifiables par ce PUT.

Exemple conceptuel après migration du projet P3.7 existant :

```json
{"configurationVersion":5,"projectRevision":1}
```

Sauvegarder ses métadonnées avec `projectRevision:1` produira une révision 2,
mais conservera `configurationVersion:5`. Une autre sauvegarde avec la révision
1 sera refusée. Une modification technique concurrente ne perd pas ses données :
le PUT général écrit seulement ses colonnes administratives, et les mutations
du catalogue gardent leur contrôle de version technique indépendant.

Angular conserve la révision lue lors de l'édition. Après succès, le composant
recharge les projets et leur révision serveur. La normalisation du corps utilise
une liste explicite de champs : ni `configurationVersion`, ni `robotConfigured`,
ni `id` ne sont transmis, même si le brouillon vient d'un objet GET complet.
Le conflit remonte sans répétition automatique ; le message demande de recharger
le projet. Aucun bouton de lancement Robot n'a été utilisé ou simulé.

## Migration Flyway additive V14

`EduPilot-ai/src/main/resources/db/test-platform/V14__separate_project_administrative_revision.sql` :

```sql
ALTER TABLE edupilot_test.test_project
    ADD COLUMN project_revision BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT test_project_revision_positive CHECK (project_revision > 0);
```

Aucun UPDATE de compteur existant, aucune modification des migrations V1–V13,
aucune écriture dans les tables Robot, aucune réécriture de signature ou audit.
La valeur 1 initialise une nouvelle séquence indépendante ; elle n'est pas une
copie ou une normalisation de la version catalogue.

La migration a été appliquée UNIQUEMENT à une base éphémère de test dans la
sandbox, jamais à P3.7. Le test compare les représentations JSON PostgreSQL des
colonnes historiques avant/après : projet (hors nouvelle colonne), profil,
ressources, mots-clés/arguments, certification signée, V1 publiée, provenance,
prévisualisation, validation métier, préparation et opération de publication.
Le cas déjà incohérent `courante=5 / validée=4` est explicitement conservé.

## Fichiers concernés

Production backend :
- `project/model/TestProject.java` : nouvelle révision administrative ;
- `project/dto/ProjectRequest.java`, `ProjectResponse.java` : contrat REST ;
- `project/repository/TestProjectRepository.java` : lecture et CAS administratif ;
- `project/service/TestProjectService.java` : révision obligatoire pour PUT ;
- `project/model/ProjectRevisionConflictException.java` et
  `project/controller/TestProjectExceptionHandler.java` : conflit HTTP explicite ;
- migration V14 ci-dessus.

Angular :
- `core/models/project.models.ts` : deux compteurs en lecture, révision en écriture ;
- `core/services/test-project.service.ts` : corps administratif explicite ;
- `features/projects/projects.component.ts` : brouillon avec révision administrative.

Tests : service et contrôleur projet, nouveau
`project/repository/ProjectRevisionPostgresIntegrationTest.java`, deux nouveaux
cas dans `robot-execution.spec-runner.ts`. Les fixtures Java construisant
`TestProject` et les fixtures Angular typées ont reçu le champ supplémentaire.
Les modifications antérieures du workspace ont été conservées.

## Validation sandbox

Java 21 et Maven 3.9.11 ; sources copiées dans
`/tmp/edupilot-project-revision-ai-7gmhery6` pour garder les produits de build
hors du dépôt. PostgreSQL natif 16.4 éphémère, sans Docker, sur loopback uniquement,
avec base réservée `edupilot_project_revision_test`. Aucun accès à la base Windows.

Commandes réellement exécutées :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -f /tmp/edupilot-project-revision-ai-7gmhery6/pom.xml -Dtest=TestProjectServiceTest,TestProjectControllerTest,ProjectRevisionPostgresIntegrationTest,ProjectRobotCatalogAdminServiceTest,ProjectRobotCatalogAdminReadServiceTest,CertifiedCatalogEligibilityServiceTest,ProjectRobotCatalogServiceTest,DesignCatalogServiceTest,ScenarioExecutionAdmissionServiceTest,VersionedRobotExecutionServiceTest,VersionedRobotExecutionControllerTest -Dedupilot.project-revision.jdbc-url=jdbc:postgresql://127.0.0.1:55439/edupilot_project_revision_test test

JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -f /tmp/edupilot-project-revision-ai-7gmhery6/pom.xml -Dtest=ProjectAccessGuardTest,AdminMutationFilterTest,LocalDraftSecurityTest,CertificationVerifierTest,RestTemplateRobotRunnerClientTest,DeterministicPreviewSemanticValidatorTest,LogicalDesignWorkflowTest,ScenarioPreparationServiceTest,ScenarioPreparationAuditServiceTest,ScenarioPublicationServiceTest test

JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -f /tmp/edupilot-project-revision-ai-7gmhery6/pom.xml -Dtest=ProjectRevisionPostgresIntegrationTest -Dedupilot.project-revision.jdbc-url=jdbc:postgresql://127.0.0.1:55439/edupilot_project_revision_test test
```

La dernière commande vérifie le test PostgreSQL final, avec le cas représentatif
5/4 ajouté, dans une nouvelle base éphémère vide. Le test exige explicitement
l'option JDBC loopback et refuse toute base contenant déjà le schéma
`edupilot_test`. Il n'est pas exécuté par défaut contre une base utilisateur.
Les clés de signature générées concernent uniquement des fixtures synthétiques :
aucune certification physique n'a été demandée au Runner.

Couvertures : sauvegarde identique, nom, description, type ; conflit de deux
connexions concurrentes avec exactement un succès ; absence de repli du compteur
technique ; anciennes requêtes refusées ; migration préservant les colonnes et
preuves historiques ; validation réelle de la signature Ed25519 et éligibilité
après sauvegarde administrative ; préservation de la référence catalogue de V1 ;
incrément technique et invalidation toujours effectifs.
La fixture de publication sert à vérifier les contraintes et la conservation des
lignes ; elle ne constitue pas une exécution ou une validation E2E D6.

Frontend : copie dans `/tmp/edupilot-project-revision-web-a7hp_oc2`, avec dépendances
Linux réutilisées depuis `/tmp/edupilot-web-check/node_modules` (les dépendances
Windows du dépôt ne sont pas modifiées). Commandes :

```bash
npm run test:unit
npm run build
```

Résultats finaux :

| Vérification | Résultat |
|---|---|
| Campagne Java ciblée | 121 réussis, 0 échec, 0 erreur, 0 ignoré |
| Sécurité, signatures, préparation, publication et contrats Runner simulés | 151 réussis, 0 échec, 0 erreur, 0 ignoré |
| PostgreSQL final après ajout du cas historique 5/4 | 8 réussis, 0 échec, 0 erreur, 0 ignoré ; ces 8 cas sont déjà inclus dans les 121 ci-dessus |
| Angular `npm run test:unit` | 458 réussis, 0 échec, 1 test D2 ignoré préexistant |
| Angular `npm run build` | Succès ; avertissements TypeScript sur des fichiers inutilisés |
| `git diff --check -- EduPilot-ai EduPilot-test-web docs` | Succès |

Soit **272 cas Java distincts réussis**, dont 8 PostgreSQL. Le contrôle global
`git diff --check` signale toujours une ligne vide finale préexistante dans
`docker-compose.p37.e2e.yml:100`, laissée intacte. Aucun test navigateur P3.7,
aucune connexion Runner réelle et aucune certification physique exécutés.

## Limites et mise en service à autoriser

1. Ce changement empêche les futures invalidations administratives ; il ne
   répare pas l'incident historique. P3.7 reste en configuration 5, validation 4,
   V1 liée à 4, sans attestation 5.
2. Une simple revalidation ne suffit donc pas. La voie compatible avec les
   contrôles actuels reste une validation/certification de la configuration 5,
   puis une nouvelle version avec provenance, approbation, préparation et
   publication cohérentes. Cela exige une autorisation distincte. V1 et toutes
   ses preuves restent conservées. Aucun compteur n'est diminué ici.
3. Le backend nécessite V14. Prévoir une mise en service coordonnée backend et
   Angular, avec rechargement des pages et relecture des projets. Les anciens
   clients sans `projectRevision` doivent recharger ; leurs PUT sont refusés.
4. Éviter les écritures par des réplicas mélangeant ancien et nouveau backend :
   l'ancien code continuerait à incrémenter le compteur catalogue. La migration
   additive seule n'empêche pas ce comportement. Un retour à l'ancien binaire
   réintroduirait le défaut, même si la nouvelle colonne reste présente.
5. ALTER TABLE nécessite un verrou PostgreSQL ; planifier la fenêtre et vérifier
   les transactions longues avant toute application réelle.
6. Aucun changement de permissions, HMAC, confiance Ed25519 ou TTL local 10d.
   Aucun déploiement, migration P3.7, certification ou lancement Robot effectué.
7. Les tests sandbox ne valent pas validation navigateur/Docker sur P3.7. Aucun
   besoin d'intervention PowerShell pour achever cette phase d'implémentation.

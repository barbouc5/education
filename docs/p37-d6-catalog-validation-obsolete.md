# P3.7 — D6 : validation du catalogue obsolète (29 octobre 2026)

## Diagnostic confirmé et limites

Les logs communiqués pour 13:22:36 UTC identifient le refus dans
`ProjectRobotCatalogService.loadRequiredForGeneration`, appelé par l'admission
D6 avant toute réservation d'exécution et tout appel Runner.
`CertifiedCatalogEligibilityService.evaluate` retourne précisément
`CATALOG_VALIDATION_OBSOLETE` lorsque la validation et sa date existent, mais que
`test_project_robot_profile.validated_configuration_version` diffère de
`test_project.configuration_version`. Le contrôle d'expiration est ultérieur :
le TTL ne cause pas ce refus, sans que cela garantisse la validité des autres
contrôles une fois cet écart corrigé. Le TTL local 10d reste inchangé.

Le dépôt contient un chemin reproductible vers cet état :
`TestProjectService.updateProject` appelle `TestProjectRepository.update`, qui
incrémente systématiquement `configuration_version`, même pour une sauvegarde
sans changement ou une modification du nom/description, sans invalider le
profil Robot. Les mutations du catalogue, elles, incrémentent la version ET
invalident validation et activation (`RobotCatalogAdminWriteRepository.invalidate`).
Elles produiraient normalement une validation manquante, pas l'écart non nul
observé. Une édition générale du projet est donc une explication étayée par le
code, mais son occurrence effective sur P3.7 exige les valeurs et traces locales.
Aucun accès aux conteneurs Windows n'est disponible depuis cette sandbox.

Ne pas confondre :

| Référence | Rôle |
|---|---|
| V4 | Mécanisme de certification physique, pas la valeur du compteur courant |
| `test_project.configuration_version` | Compteur de configuration du projet et du catalogue |
| `test_project_robot_profile.validated_configuration_version` | Compteur validé logiquement, avec `validated_at` et `activated_at` |
| `test_project_robot_profile.catalog_version` | Libellé du profil, indépendant du compteur |
| `test_project_robot_resource_certification.configuration_version` | Compteur signé par l'attestation, avec manifeste/hash et échéance |
| `test_robot_scenario_version.catalog_configuration_version` | Compteur immuable référencé par la version publiée et sa provenance |
| V1 / `version_number` | Numéro de version du scénario, indépendant du compteur catalogue |

Le contrôle sémantique impose aussi l'égalité entre catalogue courant et
catalogue de la provenance (`DeterministicPreviewSemanticValidator`). Réparer
l'éligibilité courante ne rend donc pas automatiquement une ancienne publication
exécutable. L'admission vérifie également que l'attestation archivée référencée
par l'audit de préparation existe pour le projet et la version concernés.

## Correction appliquée

L'advice HTTP D6 traitait les `PreviewException` et erreurs Runner, mais pas
`ProjectRobotCatalogUnavailableException`. Ce RuntimeException sortait donc en
500 générique ; Angular affichait `HTTP_ERROR` faute de code métier.

Désormais ce refus retourne HTTP 409, conformément au contrôleur de préparation :

```json
{"code":"PROJECT_ROBOT_CATALOG_UNAVAILABLE","message":"Catalogue Robot indisponible","catalogEligibilityStatus":"CATALOG_VALIDATION_OBSOLETE"}
```

Le sous-type est conservé lorsqu'il est disponible, sans exposer le message
interne. Aucun changement de certification, admission, sécurité, idempotence,
statut historique ou compteur. Le chemin d'édition générale du projet reste
inchangé : distinguer version de métadonnées et version du catalogue serait une
évolution fonctionnelle séparée, à valider avant implémentation.

Cette tentative a échoué avant `claimExecution` : elle n'a créé aucune nouvelle
exécution ni contacté le Runner. Cela n'exclut pas qu'une tentative antérieure
ait déjà réservé la même clé. Ne pas répéter le lancement pour diagnostiquer.

## Vérifications Windows — lecture seule, une étape à la fois

Depuis la racine du dépôt, première commande (aucun secret) :

```powershell
Invoke-RestMethod -Method Get -Uri 'http://localhost:18083/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog' | Select-Object projectId,configurationVersion,state,executionState,@{n='validatedConfigurationVersion';e={$_.profile.validatedConfigurationVersion}},@{n='validatedAt';e={$_.profile.validatedAt}},@{n='activatedAt';e={$_.profile.activatedAt}}
```

Comparer ensuite toutes les références dans une transaction explicitement en
lecture seule. La commande utilise uniquement le conteneur PostgreSQL existant ;
elle ne démarre rien. Confirmer son nom si le projet Compose diffère.

```powershell
@'
BEGIN READ ONLY;
SELECT p.id, p.configuration_version AS current_version, p.updated_at,
       r.catalog_version, r.validated_configuration_version, r.validated_at, r.activated_at
FROM edupilot_test.test_project p
LEFT JOIN edupilot_test.test_project_robot_profile r ON r.project_id = p.id
WHERE p.id = '00000000-0000-0000-0000-000000000001';
SELECT id, configuration_version, verified_at, expires_at, manifest_hash, attestation_hash
FROM edupilot_test.test_project_robot_resource_certification
WHERE project_id = '00000000-0000-0000-0000-000000000001'
ORDER BY created_at DESC, verified_at DESC, id DESC LIMIT 10;
SELECT id, scenario_id, version_number, catalog_configuration_version
FROM edupilot_test.test_robot_scenario_version
WHERE project_id = '00000000-0000-0000-0000-000000000001'
  AND id = '0ceddf1c-18ea-4f4f-a242-1000fb3111e1';
ROLLBACK;
'@ | docker exec -i edupilot-p37-postgres-1 psql -X -v ON_ERROR_STOP=1 -U edupilot_it -d edupilot_it
```

Ces colonnes excluent signatures, nonces, rapports signés et secrets.
`updated_at` seul ne prouve pas l'opération d'origine ; confronter la chronologie
aux journaux d'édition du projet disponibles. Aucune modification SQL proposée.

## Remise en cohérence proposée — à autoriser séparément

1. Comparer les valeurs ci-dessus et vérifier la configuration logique avec
   `GET /api/test-projects/{projectId}/robot-catalog/validation`. Suspendre toute
   édition de projet/catalogue pendant l'intervention.
2. Si les données confirment une validation obsolète, appeler l'API existante
   `POST .../robot-catalog/validate` avec
   `{"expectedConfigurationVersion":<version courante lue>}`. Cette opération
   valide réellement la configuration, ne copie pas aveuglément un compteur et
   n'incrémente pas la version. Conserver les autorisations et le jeton admin
   existants ; ne pas les afficher.
3. Vérifier l'attestation de la version COURANTE : projet, manifeste, signature,
   intégrité, échéance et preuves physiques. Une attestation d'une ancienne
   version ne peut pas être réétiquetée ni réutilisée pour une autre version.
   Si elle manque ou n'est plus valide, la certification physique est une
   opération distincte à autoriser, nécessitant le Runner et le routage AI
   contrôlé : `POST .../certify`, puis `POST .../physical-proof`, même corps de
   version attendue. Ne pas modifier le TTL ni le confinement pour contourner
   un contrôle. Une certification seule ne répare pas la validation logique.
4. `POST .../activate` avec la même version attendue après validation des
   preuves, puis `GET .../eligibility` : exiger HTTP 200 et `ELIGIBLE`.
   Les opérations utilisent le verrouillage/version attendue serveur ; en cas
   de conflit, relire les données plutôt que forcer.
5. Alternative locale : `POST .../prepare-local` orchestre validation,
   certification physique, preuves et activation sans recréer le catalogue ni
   incrémenter sa configuration. Ce n'est pas une simple lecture : il peut
   appeler le Runner et écrire de nouvelles preuves. Il retourne aussi HTTP 200
   avec `BLOCKED` : vérifier le corps et l'éligibilité finale. Ne pas l'appeler
   maintenant sans accord sur cette intervention.
6. Si la publication V1 référence une ancienne configuration, arrêter ici.
   Ne pas diminuer le compteur, réécrire la version publiée ou ses preuves, ni
   déplacer son approbation. Une nouvelle version avec provenance courante,
   validation métier correspondant à son contenu, préparation et publication
   constitue un travail séparé à autoriser. Conserver V1 et tous ses audits.
7. Le déploiement du correctif HTTP nécessite un accord avant rebuild/recréation
   AI. Aucune commande de déploiement ou de lancement n'est exécutée ici.
   Reprendre la validation Angular uniquement après cohérence démontrée et
   autorisation explicite d'une nouvelle exécution.

Les POST de réparation ne sont volontairement pas fournis comme commandes
prêtes à exécuter tant que la version courante et la compatibilité V1 ne sont
pas connues. Les deux étapes PowerShell ci-dessus suffisent à déterminer la
branche de réparation sans affecter P3.7.

## Vérification sandbox

Commande réellement exécutée sur une copie temporaire des sources courantes,
avec Java 21, sans conteneur ni Runner réels :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -f /tmp/edupilot-d6-http500-5pi_y8pg/pom.xml -Dtest=VersionedRobotExecutionControllerTest,VersionedRobotExecutionServiceTest,CertifiedCatalogEligibilityServiceTest,ProjectRobotCatalogServiceTest,ScenarioExecutionAdmissionServiceTest,LocalDemoCatalogPreparationServiceTest test
```

Résultat : **83 tests, 0 échec, 0 erreur, 0 ignoré**.

| Suite | Tests |
|---|---:|
| VersionedRobotExecutionControllerTest | 14 |
| VersionedRobotExecutionServiceTest | 28 |
| CertifiedCatalogEligibilityServiceTest | 16 |
| ProjectRobotCatalogServiceTest | 10 |
| ScenarioExecutionAdmissionServiceTest | 5 |
| LocalDemoCatalogPreparationServiceTest | 10 |

Nouvelles couvertures : HTTP 409 et sous-types (y compris absence de sous-type),
message interne non exposé, validation obsolète rejetée avant lecture de la
certification même non expirée, absence de réservation/appel Runner lors de deux
demandes identiques refusées, orchestration locale simulée dans l'ordre
validation → certification → preuves → activation à version constante.
Les clients et écritures de réparation sont simulés : aucun lancement Robot,
aucune certification physique réelle, aucun POST vers P3.7.
Les suites existantes couvrent également admission, intégrité des rapports,
permissions, idempotence et conservation du statut UNKNOWN.

`git diff --check` passe sur les cinq fichiers Java concernés. Le contrôle
global signale une ligne vide finale préexistante dans
`docker-compose.p37.e2e.yml:100`, laissée intacte.
Aucune validation PostgreSQL réelle ou navigateur/Docker E2E effectuée pour ce
correctif : la validation D6 reste à reprendre après diagnostic local et accord.

Fichiers de cette intervention :
- `VersionedRobotExecutionExceptionHandler.java` (seul changement de production) ;
- tests `VersionedRobotExecutionControllerTest`, `VersionedRobotExecutionServiceTest`,
  `CertifiedCatalogEligibilityServiceTest`, `LocalDemoCatalogPreparationServiceTest` ;
- ce rapport et mise à jour de `p37-d6-http500-diagnostic.md`.

Les modifications préexistantes du workspace ont été conservées.

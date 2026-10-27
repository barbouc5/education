# P3.7 — Audit préalable de V13

Date : 2026-10-26. Périmètre : étape 1 uniquement, lecture seule du dépôt et inventaire Docker. Aucune migration, reconstruction ou modification de base exécutée.

## Résultat

**PASS pour la compatibilité statique avec les migrations V1–V12 du dépôt. NON VÉRIFIÉ pour la base P3.7 réelle.** Le contexte Docker accessible est `default`, endpoint `unix:///var/run/docker.sock`, serveur 29.7.2. `docker compose ls --format json` retourne `[]`, aucun conteneur n’est présent, et le volume `edupilot-p37-postgres` n’est pas visible. Aucun changement de contexte ou lancement de conteneur n’a été effectué.

Fichier examiné : `EduPilot-ai/src/main/resources/db/test-platform/V13__separate_catalog_design_admission.sql`.
SHA-256 : `59194ba65b9e1198b3653903b1553f9700a9baf7b747a8d34ed72b0f7ea5e9fb`.

```sql
-- Separate explicit logical admission from technical activation/certification.
ALTER TABLE edupilot_test.test_project_robot_profile
    ADD COLUMN design_enabled BOOLEAN NOT NULL DEFAULT FALSE;

-- Conservative compatibility: only previously active, currently validated catalogues are enabled.
-- Other catalogues require an explicit POST /validate (no Runner required).
UPDATE edupilot_test.test_project_robot_profile profile
   SET design_enabled = TRUE
  FROM edupilot_test.test_project project
 WHERE project.id = profile.project_id
   AND profile.catalog_configured AND profile.resources_configured
   AND profile.activated_at IS NOT NULL AND profile.validated_at IS NOT NULL
   AND profile.validated_configuration_version = project.configuration_version;
```

## Schéma, contraintes et données

- V1 crée `test_project` dans le schéma Flyway par défaut `edupilot_test`. V2 crée `test_project_robot_profile` avec sa PK `project_id` et sa FK vers le projet (`ON DELETE RESTRICT`). V3 ajoute les colonnes de validation/activation utilisées par V13. Les types et noms correspondent ; PostgreSQL 15 est la version déclarée dans Compose.
- V13 ajoute uniquement un booléen NOT NULL avec défaut constant FALSE. Elle ne supprime ni contrainte, ni index, ni FK. Les contraintes V3 liant version/date de validation et activation/validation sont conservées. Aucun trigger sur le profil n’est défini dans V1–V12. Une dérive réelle du schéma ou des triggers ajoutés manuellement reste à exclure.
- La jointure du backfill utilise deux clés primaires : au plus un projet par profil. Aucun nouveau besoin d’index sur `design_enabled` : les lectures applicatives se font par `project_id`.
- Tous les profils obtiennent d’abord FALSE. Le backfill met TRUE uniquement pour les profils configurés, activés et validés à la version courante. Il modifie donc un nouvel attribut de lignes historiques, sans modifier leurs anciens champs. Si « aucune modification des données historiques » interdit aussi ce nouvel attribut, le backfill doit être retiré avant accord ; tous les profils nécessiteraient alors une validation logique explicite.
- Le backfill ne vérifie ni `project.active`, ni `robot_configured`, ni le contenu logique courant, ni l’ordre des dates activation/validation. Ce n’est pas une admission suffisante : `DesignCatalogService` revérifie les autorisations de conception du projet, la version et la validité logique. Aucun statut technique n’est accordé par ce booléen. La fraîcheur physique est volontairement exclue du backfill.
- Le compteur partagé de configuration reste inchangé. Une validation obsolète reste bloquante.

## Preuves et sécurité

- V9 conserve les preuves dans des objets JSONB sans contrainte imposant `schemaVersion = 1`. Les schémas 1 et 2 sont donc acceptables pour le stockage existant.
- V13 ne touche ni aux JSONB, ni aux HMAC/hashes, ni aux attestations, ni aux tables de scénarios, validation métier, publication ou exécution. Les triggers d’immutabilité existants restent en place.
- Le code maintient l’omission de `logicalCatalog` pour le schéma 1 et ses contrôles historiques ; le schéma 2 exige son snapshot logique. Cette conclusion repose sur la lecture du code et les régressions précédentes, pas sur une vérification des preuves de la base réelle pendant cet audit.
- Aucun TTL, mécanisme Ed25519/SHA-256/HMAC ou contrôle technique n’est modifié par V13. Aucun appel Runner ou Ollama n’est nécessaire à la migration.

## Risques et retour arrière

- `ALTER TABLE ADD COLUMN` prend un verrou ACCESS EXCLUSIVE. Le défaut constant bénéficie de l’ajout rapide de colonne de PostgreSQL 15, mais l’acquisition du verrou peut attendre et bloquer d’autres opérations. Le backfill UPDATE produit WAL et versions de lignes ; son volume réel n’est pas mesuré.
- Ces deux instructions sont transactionnelles sous PostgreSQL ; Flyway les exécute normalement dans une même transaction. Aucune directive non transactionnelle n’apparaît dans V13. La configuration effective doit être vérifiée avant application. Ne pas tester le DDL sur la base réelle, même sous ROLLBACK, avant accord.
- Le script n’est pas rejouable manuellement : la colonne déjà présente entraîne un échec. Flyway doit gérer son application unique ; ne pas ajouter IF NOT EXISTS pour masquer une dérive.
- Aucune suppression de données n’est présente. Après commit, il n’y a toutefois aucun script de retour arrière fourni. Retirer ultérieurement la colonne supprimerait les nouveaux états d’admission et nécessite une décision explicite ; ne pas supprimer d’entrée Flyway ni réécrire une migration déjà appliquée.
- Flyway est activé au démarrage de `ai` : démarrer l’image reconstruite peut appliquer V13 automatiquement. La reconstruction seule n’applique pas la migration. Le démarrage doit rester soumis à l’accord demandé.
- Le nouveau backend exige cette colonne. Un retour à un ancien backend peut aussi ignorer la gestion de `design_enabled` lors de mutations ; ne pas promettre un retour applicatif transparent.

## Commandes de contrôle exécutées

Lectures de fichiers : `cat AGENTS.md`, `cat` des migrations V1, V2, V3, V9, V10 et V13 ; `sed`/`rg` sur `application.yml`, les fichiers Compose, les migrations V1–V13 et les services de conception/preuves ; `nl -ba` de V13.

Inventaire Docker (aucun secret ni environnement rendu) :

```sh
docker version --format '{{.Server.Version}}'
docker compose ls --format json
docker ps --filter label=com.docker.compose.project=edupilot-p37 --format '{{.ID}}\t{{.Names}}\t{{.Label "com.docker.compose.service"}}\t{{.Status}}'
docker context show
docker context ls --format '{{.Name}}\t{{.Current}}\t{{.DockerEndpoint}}'
docker ps -a --format '{{.Names}}\t{{.Label "com.docker.compose.project"}}\t{{.Status}}'
docker volume ls --format '{{.Name}}'
sha256sum EduPilot-ai/src/main/resources/db/test-platform/V13__separate_catalog_design_admission.sql
git status --short -- EduPilot-ai/src/main/resources/db/test-platform/V13__separate_catalog_design_admission.sql
```

## Conditions avant application

Avis favorable au SQL actuel sous réserve de l’accord explicite sur le backfill et d’un précontrôle en lecture seule de la vraie base P3.7 : historique Flyway V1–V12/checksums/absence de V13, colonnes et types réels, absence de `design_enabled`, contraintes/index/FK/triggers, droits et propriétaire, nombre de profils concernés, verrous/transactions actives, existence d’un point de restauration exploitable. Aucun `repair`, reset ou changement automatique de schéma ne doit servir à résoudre une divergence.

La connexion au véritable environnement `edupilot-p37` doit être disponible avant de lever cette réserve. Les étapes 2 à 5 n’ont pas été commencées.

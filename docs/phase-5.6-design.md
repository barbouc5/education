# Phase 5.6 — conception : historique, comparaison, rejeu et rétention

Statut : 5.6.1 est implémentée dans le code mais non déployée ; 5.6.2 à 5.6.6 restent en conception et ne doivent pas être implémentées sans validation explicite.

## Base existante à réutiliser

Les migrations V5–V7 fournissent déjà :

- `test_robot_scenario` : identité et statut du scénario, portée projet ;
- `test_robot_scenario_version` : plan JSON, source Robot, SHA-256, version du catalogue, publication immuable ;
- `test_robot_execution` : version, projet, environnement, identifiants AI/Runner, statuts, dates, code de sortie, erreur et clé d’idempotence ;
- `test_robot_execution_report` : type, référence opaque, SHA-256, taille et date.

Les clés étrangères composites protègent le rattachement projet/version/environnement ; les rapports et versions sont en `ON DELETE RESTRICT`. Les API existantes listent les exécutions d’un scénario sans pagination et exposent le détail, le refresh et les métadonnées de rapports. Elles sont situées dans `VersionedRobotExecutionController` et `RobotScenarioPersistenceRepository`.

Limites factuelles : aucun résultat par étape Robot, aucune durée enregistrée directement, aucun lien de rejeu, aucune règle de rétention ni audit de purge ne sont aujourd’hui persistés. La durée peut être calculée seulement si `started_at` et `finished_at` sont présents. Les résultats détaillés par étape ne doivent donc pas être inventés.

## 5.6.1 — Historique des exécutions

### Besoin

Un analyste autorisé consulte l’historique isolé d’un projet, puis filtre par scénario, version, environnement, statut et période.

### Conception

- Conserver l’endpoint actuel de liste par scénario pour compatibilité.
- Ajouter une lecture paginée projet : `GET /api/test-projects/{projectId}/robot-executions?scenarioId=&versionId=&environmentId=&status=&from=&to=&page=&size=&sort=`.
- Réponse explicite : `content`, `page`, `size`, `totalElements`, `sort`; taille bornée côté serveur et liste blanche de tris (`queuedAt`, `startedAt`, `finishedAt`, `status`).
- Repository : requête paramétrée avec jointures scénario/version/environnement ; index composé à ajouter seulement après mesure du plan PostgreSQL. L’index actuel `project_id, environment_id, queued_at` est réutilisable pour un sous-ensemble des filtres.
- Rapports : liste des métadonnées par exécution via l’endpoint existant ; téléchargement par type après contrôle projet/exécution.

### Sécurité et tests

Le `projectId` reste le filtre d’autorité obligatoire dans toutes les requêtes. Tester pagination stable, tris interdits, dates invalides, accès interprojet et absence de fuite du total d’un autre projet.

## 5.6.2 — Comparaison de deux exécutions

### Données comparables aujourd’hui

Statut, dates/durée calculée, environnement, version, version de catalogue, SHA-256 du plan/source, code de sortie, message d’erreur tronqué et métadonnées de rapports.

### API proposée

`GET /api/test-projects/{projectId}/robot-executions/compare?left={id}&right={id}`. Les deux exécutions doivent appartenir au même projet ; l’API renvoie deux instantanés et les différences calculées par le serveur.

Elle ne prétend pas comparer des étapes Robot, captures ou causes détaillées : ces données ne sont pas structurées en PostgreSQL. Les rapports restent des artefacts référencés et non des données de comparaison interprétées.

## 5.6.3 — Rejeu explicite

### Règles

- Un rejeu ne cible qu’une version `PUBLISHED` immuable.
- Il crée toujours une nouvelle exécution et exige une nouvelle clé d’idempotence.
- Il réutilise côté serveur la version et l’environnement de l’exécution d’origine ; aucun chemin Robot client n’est accepté.
- Une exécution `UNKNOWN` n’est jamais relancée automatiquement.

### Évolution proposée

Ajouter, après validation, `replayed_from_execution_id UUID NULL REFERENCES test_robot_execution(id) ON DELETE RESTRICT`, avec contrôle applicatif de même projet. Une migration additive V8 serait nécessaire. API : `POST /api/test-projects/{projectId}/robot-executions/{executionId}/replay` avec `idempotencyKey`; elle délègue au flux de lancement existant après contrôles d’autorisation, de version et d’environnement.

Tests : version DRAFT refusée, clé réutilisée rejetée si paramètres incompatibles, absence de lancement automatique, lien d’origine immuable et isolation interprojet.

## 5.6.4 — Rétention

### Politique cible

Politique configurable par projet : durée de conservation, nombre minimal d’exécutions récentes par scénario/version et conservation renforcée des preuves métier. Les versions publiées et les exécutions restent protégées par défaut.

La notion de « certification fonctionnelle » n’est pas présente dans le modèle d’exécution actuel. Avant toute protection automatique, la phase doit définir son propriétaire, son identifiant et son lien à une version/exécution. Il serait incorrect de la déduire d’un simple `PASSED` ou de la certification du catalogue.

### Évolutions envisagées, non approuvées

- table de politique de rétention par projet ;
- table immuable d’audit de purge (demandeur, critères, simulation, éléments sélectionnés, résultat, horodatage) ;
- champ ou table de verrou de conservation une fois le domaine « certification fonctionnelle » défini.

La purge doit commencer par un endpoint de simulation, produire une liste paginée d’impacts, demander une confirmation autorisée et supprimer dans l’ordre rapports puis exécutions, sans jamais contourner les références `RESTRICT`. Aucune suppression réelle n’appartient à cette conception.

## 5.6.5 — Interface `EduPilot-test-web`

Écrans à prévoir :

1. Historique projet/scénario : filtres, pagination, tri, statut et durée.
2. Détail d’exécution : identité, version, environnement, horodatages, erreur, rapports persistés.
3. Consultation/téléchargement de rapports : uniquement au travers des références validées par l’API.
4. Comparaison : deux sélecteurs d’exécution du même projet et différences réellement disponibles.
5. Rejeu : confirmation explicite, affichage version/environnement résolus par serveur, nouvelle clé d’idempotence gérée côté client sans exposer de secret.
6. Rétention : vue administrateur distincte, simulation et confirmation ; aucun bouton dans le parcours analyste standard.

Les mutations restent désactivées tant que l’identité métier et les droits fins ne sont pas disponibles. Le token `X-EduPilot-Admin-Token` ne doit jamais être exposé dans Angular.

## 5.6.6 — Découpage, dépendances et acceptation

| Sous-phase | Livrable | Dépend de | Critère d’acceptation |
|---|---|---|---|
| 5.6.1 | API/repository paginés, écran historique | V5–V7 | aucune fuite interprojet ; pagination stable |
| 5.6.2 | API et écran comparaison | 5.6.1 | seulement les champs persistés sont comparés |
| 5.6.3 | rejeu explicite, migration V8 si validée | 5.6.1, décision droits | nouvelle exécution liée, aucun auto-rejeu UNKNOWN |
| 5.6.4 | simulation de rétention et audit | décision métier certification | aucune suppression réelle sans confirmation |
| 5.6.5 | écrans Angular intégrés | APIs précédentes | aucun secret administrateur frontend |
| 5.6.6 | tests intégrés et guide d’exploitation | toutes | isolation, idempotence et non-régression vérifiées |

## Décisions à valider avant développement

1. Modèle d’identité et de rôles métier pour lecture, rejeu et rétention.
2. Définition métier, propriétaire et lien de la « certification fonctionnelle ».
3. Limites de pagination, tris et période de recherche.
4. Politique de rétention par défaut, exemptions et procédure d’approbation de purge.
5. Acceptation de la migration V8 pour la relation de rejeu, puis migrations ultérieures de rétention.
6. Stratégie de disponibilité des fichiers de rapports après redémarrage Runner : métadonnées persistées ne signifient pas nécessairement service Runner disponible.

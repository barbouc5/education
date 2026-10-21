# Phase 5.7 — RBAC et certification fonctionnelle

## Audit

Les migrations V1 à V8, les services de scénarios/exécutions et Angular ont été
inspectés. Le backend n'a pas de fournisseur d'identité ni de principal
authentifié. `AdminMutationFilter` contrôle toutes les méthodes non sûres sous
`/api/test-projects/**` avec l'unique token `EDUPILOT_ADMIN_TOKEN`. Ce token ne
porte ni identité, ni rôle, ni projet : il ne peut pas fournir du RBAC ou une
certification fonctionnelle traçable. Les GET restent accessibles dans le
réseau d'intégration.

Les repositories scénario/exécution sont déjà project-scoped, mais ce
cloisonnement de données n'est pas une autorisation. La version de scénario ne
connaît que `DRAFT` et `PUBLISHED`; V5 interdit toute mutation de PUBLISHED.
La publication écrit une suite via `RobotSuitePublisher`. Les certifications
Ed25519 de catalogue/ressources sont techniques et indépendantes d'une
certification métier.

## Matrice rôles / permissions

| Action | ADMIN | ANALYST | CERTIFIER | EXECUTOR | VIEWER |
|---|---:|---:|---:|---:|---:|
| Consulter scénarios, historique et rapports | oui | oui | oui | oui | oui |
| Créer/modifier/archiver un DRAFT | oui | oui | non | non | non |
| Soumettre à certification | oui | oui | non | non | non |
| Certifier, rejeter, retourner en modification | oui | non | oui | non | non |
| Publier une version CERTIFIED | oui | non | oui | non | non |
| Exécuter ou rejouer une version PUBLISHED | oui | oui | oui | oui | non |
| Administrer les habilitations projet | oui | non | non | non | non |

Le refus est la règle par défaut. Les affectations sont par projet; le serveur
dérive le rôle d'un principal vérifié, jamais d'un champ Angular ou d'un en-tête
libre. Les GET de rapports doivent eux aussi vérifier cette affectation.

## APIs existantes et permissions cibles

| Famille | Endpoints actuels | Permission |
|---|---|---|
| Projet/environnement | `/api/test-projects/**` | VIEWER / ADMIN en mutation |
| Scénarios | `/scenarios/**` | VIEWER, ANALYST, CERTIFIER selon commande |
| Publication | POST `publish` | CERTIFIER |
| Exécution, refresh, replay | POST exécution | EXECUTOR |
| Historique, comparaison, rapports | GET robot-executions | VIEWER |
| Catalogue Robot | robot-catalog | VIEWER / ADMIN en mutation |

## Schéma proposé

Après décision d'identité, créer les migrations suivantes :

* `edupilot_user(id, external_subject unique, display_name, active, dates)`;
* `test_project_membership(project_id, user_id, role, dates)`, unique
  `(project_id,user_id)`, FKs RESTRICT;
* `test_robot_scenario_version_certification` append-only : version, projet,
  décision CERTIFIED/REJECTED, commentaire, décideur, date;
* état workflow de version : DRAFT, IN_REVIEW, CERTIFIED, PUBLISHED, avec la
  décision qui autorise la publication;
* `test_project_audit_event` append-only : projet, acteur, action, cible,
  métadonnées JSON sans secret et date.

Les clés composites `(id, project_id)`, l'isolation et les contraintes RESTRICT
doivent être conservées. Index requis : membership `(project_id,user_id)`,
certification `(version_id,decided_at DESC)` et audit
`(project_id,occurred_at DESC)`.

Les versions PUBLISHED V1–V8 restent exécutables et lisibles, mais ne sont pas
certifiées rétroactivement : leur origine doit être `LEGACY_UNCERTIFIED` ou un
statut workflow `PUBLISHED_LEGACY`. Une nouvelle publication exige CERTIFIED.

## Workflow métier

`DRAFT -> IN_REVIEW -> CERTIFIED -> PUBLISHED`.

ANALYST soumet explicitement; CERTIFIER ou ADMIN décide explicitement et son
identité/date sont persistées. Un rejet ou retour exige une nouvelle version
DRAFT : le contenu certifié n'est pas modifié. PUBLISHED, PASSED et
certification fonctionnelle sont trois états distincts.

## Lots et validation

* **5.7.1** : fournisseur d'identité, migrations, memberships,
  ProjectAuthorizationService, 401/403 et tests PostgreSQL réels de refus,
  rôle, isolation et absence de fuite GET.
* **5.7.2** : transitions métier, audit append-only, publication conditionnée,
  concurrence, immutabilité et héritage historique sans toucher Ed25519.
* **5.7.3** : contexte utilisateur Angular, visibilité UX non sécuritaire,
  journal, erreurs 401/403 et E2E. Aucun token admin dans le navigateur.

Un futur script Windows doit exiger `-ConfirmDeploy`, `desktop-linux`, labels
des six conteneurs `edupilot-it`, sauvegarde PostgreSQL lisible, compteurs
historiques et manifeste SHA-256 des rapports. Il ne devra reconstruire que
`ai`, puis `test-web` si nécessaire, sans down -v, suppression, restauration
automatique, ni modification du catalogue/volumes.

## Décision

**NO-GO pour 5.7.1 tant que le fournisseur d'identité et le provisionnement des
utilisateurs ne sont pas validés.** Transformer le token admin global ou un
en-tête X-Role en identité accepterait un rôle librement déclaré par le client,
contrairement aux exigences de sécurité et de traçabilité.

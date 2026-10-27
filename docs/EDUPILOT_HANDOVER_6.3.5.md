# EduPilot — Document de passation vers la phase 6.3.5

## 1. Contexte

Projet : EduPilot

Répertoire : `D:\dev\IA\EduPilot-project`

Branche de travail : `feature/ba-ia-robot-generation`

Objectif : permettre aux analystes métier de décrire des tests fonctionnels en langage naturel, de les transformer en scénarios Robot Framework et de gérer leur cycle de vie.

## 2. État des phases

### Phase 6.3.1 — Analyse du mapping métier vers Robot

Analyse terminée.

### Phase 6.3.2 — Contrat de capacités et diagnostics

Implémentation réalisée et validée par des tests ciblés.

Capacités métier : NAVIGATION, PAGE_TITLE_VERIFICATION, SHELL_VERIFICATION et UNSUPPORTED.

Diagnostics de mapping déterministes, avec refus des mappings incomplets.

### Phase 6.3.3 — Registre fermé et éligibilité du catalogue

Implémentation réalisée.

Registre fermé des capacités Robot et contrôle de l'éligibilité du catalogue certifié V4.

Aucun mot-clé Robot proposé par le LLM ne fait autorité.

### Phase 6.3.4 — Assemblage déterministe du RobotPlan

Implémentation réalisée.

Composant principal : `DeterministicRobotPlanAssembler`.

Assemblage à partir d'une compréhension métier validée, d'un mapping intégral et d'un snapshot certifié cohérent.

Validation finale avec `RobotPlanValidator`.

Aucune persistance, génération `.robot`, publication ou exécution.

Dernier bilan rapporté par Codex :
- 183 tests ciblés réussis.
- 1 test de chargement Spring réussi.
- Compilation Java 21 réussie.
- `git diff --check` réussi.

Ces résultats sont ceux des rapports Codex ; ils devront être revérifiés si nécessaire.

## 3. Phase 6.3.5 — Architecture retenue

Objectif : persister un scénario DRAFT à partir d'un RobotPlan déterministe déjà assemblé.

Stratégie retenue : preview opaque conservé côté serveur.

Le serveur conserve le plan canonique, la traçabilité, le projet, les versions du catalogue, du registre et du ruleset, l'empreinte d'intégrité et l'état de consommation.

Angular reçoit un identifiant opaque `previewId`.

Lors de la création du DRAFT, le serveur recharge et revalide toutes les informations nécessaires. Un RobotPlan transmis par Angular ne constitue jamais une autorité de confiance.

La création du scénario ACTIVE, de sa version DRAFT et la consommation du preview doivent être atomiques.

## 4. Évolution PostgreSQL prévue

La table `test_robot_scenario_version` impose actuellement des champs non nuls pour la source Robot et son SHA-256.

Prévoir une migration permettant un DRAFT sans source Robot, tout en conservant les garanties de publication et la compatibilité avec les versions historiques.

Prévoir une table dédiée aux previews et la conservation de la provenance déterministe.

Aucune migration n'a encore été autorisée ou réalisée dans le cadre de 6.3.5.

## 5. Décision sur la sécurité temporaire

L'authentification réelle, les rôles et les autorisations projet seront développés dans une phase sécurité ultérieure.

Pour 6.3.5, prévoir des contrats Java stables pour :
- l'identité courante ;
- les droits d'accès aux projets ;
- le droit de créer un DRAFT ;
- l'identification de l'auteur ;
- la distinction entre identité simulée et authentifiée.

Une implémentation mock est autorisée uniquement pour les environnements locaux/de développement.

Le mock doit être désactivé par défaut et interdit en production.

Il ne doit pas transformer un header client libre ou le token administrateur partagé en identité fiable.

Les auteurs simulés doivent être identifiables dans la provenance.

La protection administrative existante doit être conservée.

Cette décision architecturale n'est pas encore implémentée.

## 6. Découpage envisagé

### 6.3.5-A

Contrats de sécurité et mock local, migration PostgreSQL, stockage des previews et création transactionnelle des DRAFT.

### 6.3.5-B

Tests d'intégration PostgreSQL, concurrence, idempotence, rollback, expiration, isolation projet et compatibilité historique.

Le découpage précis reste à valider avant implémentation.

## 7. Contraintes impératives

- Aucun nouvel appel Ollama pendant la création DRAFT.
- Aucun plan partiel persisté.
- Aucune génération automatique de source `.robot`.
- Aucune publication ni exécution.
- Aucune certification automatique.
- Aucun contournement des contrôles V4.
- Aucun commit ou push sans autorisation explicite.
- Préserver toutes les modifications Git existantes.
- Préserver les fichiers `img.png`, `img_1.png`, `img_2.png`, `img_3.png`.
- Préserver les données PostgreSQL, les volumes Docker et les ressources Robot certifiées.

## 8. Réserves connues

- Test PostgreSQL/Testcontainers de certification à rejouer.
- Diagnostic d'écart de version de la phase 6.3.3 à préciser.
- Expiration de l'attestation V4 après 15 minutes.
- Tests transactionnels PostgreSQL de 6.3.5 encore à concevoir et exécuter.

## 9. Première tâche de la nouvelle session Codex

Lire ce document, examiner l'état Git et les classes existantes, puis adapter l'analyse architecturale 6.3.5 à la décision du mock de sécurité local.

Ne modifier aucun code et ne créer aucune migration à cette première étape.

Présenter les contrats Java, la configuration de sécurité, le schéma PostgreSQL proposé, les impacts sur les flux historiques et les tests à prévoir.

Attendre une validation explicite avant l'implémentation.
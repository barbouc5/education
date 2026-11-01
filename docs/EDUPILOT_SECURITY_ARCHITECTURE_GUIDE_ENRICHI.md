# Guide de l’architecture de sécurité EduPilot

> Support de formation fondé sur le commit `d7e624c654f1790cbb986d6b5e0d07e50e46feed`, branche `feature/ba-ia-robot-generation`. Rédaction : 27 octobre 2026. Analyse statique des sources, pas certification d’un déploiement.

## 1. Conclusions et niveau de preuve

### 1.1 Les points essentiels à maîtriser

1. **Conception et exécution ont deux admissions distinctes.** Une preuve déterministe de schéma 2 permet découverte, Preview, DRAFT et validation métier avec un catalogue logiquement valide, sans Runner ni attestation physique fraîche. Préparation de source, publication et admission à l’exécution déterministe conservent V4.
2. **L’identité P3.7 est simulée.** `LocalDraftSecurity` fournit une identité serveur et des permissions explicites. Ce n’est pas une authentification utilisateur de production. Les tokens administrateur et Runner ont d’autres rôles.
3. **SHA-256, HMAC et Ed25519 ne sont pas interchangeables.** Un hash détecte une divergence avec une référence de confiance ; un HMAC authentifie avec un secret partagé ; Ed25519 sépare clé privée de signature et clé publique de vérification.
4. **`ACTIVE` ne signifie pas exécutable.** Validation logique, version courante, signature V4, dates, ressources et image doivent rester cohérentes pour l’admission technique.
5. **La cryptographie ne suffit pas.** Permissions, portée projet/scénario/version, reconstruction, idempotence, transactions et snapshot des octets ferment d’autres attaques.
6. **Les contrats historiques restent différents.** Certaines anciennes routes ne passent pas par les nouvelles gardes. Même l’exécution versionnée possède une branche historique.
7. **Un rapport authentique peut contenir du HTML dangereux.** Le téléchargement versionné vérifie les octets ; l’ancien écran peut ouvrir du HTML sur l’origine applicative.
8. **Le socket Docker est critique.** Les Compose du dépôt, y compris le bootstrap P3.7, le montent sur le Runner. Les restrictions des conteneurs enfants ne neutralisent pas les privilèges du démon.
9. **Les anciennes clés font partie des actifs à conserver.** La rotation HMAC doit préserver la vérification des archives sans réécrire leurs preuves.
10. **Le dépôt n’atteste pas une configuration prête pour OpenShift.** Identité réelle, réseau, TLS, secrets, socket, audit externe et rapports nécessitent une qualification de production.

### 1.2 Méthode, opérations et incertitudes

Cette mission a lu sources, tests, migrations, documentation et configurations non secrètes, et vérifié branche/HEAD par Git. Aucun test applicatif, appel API, accès PostgreSQL ou commande Docker/Kubernetes n’a été exécuté. Aucun secret n’a été lu, créé ou renouvelé. Seul ce guide est ajouté, sans commit ni push.

**Toutes les commandes PowerShell de ce document sont proposées, non exécutées pendant la mission.** Un résultat attendu n’est pas observé. Les comptes rendus existants concernent leurs propres dates et environnements ; ils ne sont pas repris comme des PASS actuels.

| Qualification | Signification |
|---|---|
| Implémenté | Chemin concret dans les sources ; comportement du déploiement non présumé |
| Simulé | Adaptateur local ou dépendance remplacée par un double |
| Partiel | Contrôle présent avec couverture ou exploitation incomplète |
| Prévu / recommandé | Objectif sans implémentation démontrée dans le périmètre |
| Non vérifié à l’exécution | Nécessite l’observation d’un service, d’un réseau ou d’une base |

Inconnues : secrets réellement déployés, ACL Windows, migrations appliquées, démon Docker Desktop actif, images lancées, politiques externes, capacités du stockage monté. L’isolation effective du Runner Sandbox évoquée dans les procédures antérieures ne découle pas du seul overlay Compose commité.

Périmètre : AI, Runner, test-web, Compose, migrations, tests et docs. Les composants historiques backend/web ne sont pas assimilés à une implémentation d’identité de l’API AI. Le script de vérification et les ressources E2E dans `EduPilot-web` participent toutefois à la chaîne étudiée.

## 2. Menaces, architecture et responsabilités

Les mécanismes cherchent à empêcher : usurpation d’acteur par le navigateur, accès interprojet, injection de code/mots-clés Robot, usage d’une configuration obsolète, falsification d’une preuve en base, rejeu d’autorisation, remplacement d’un fichier après contrôle, traversée de chemin/symlinks, doubles exécutions après timeout et lecture de rapports altérés.

Ils ne constituent pas une protection complète contre un administrateur d’hôte, un backend possédant les clés compromis, une ressource approuvée mais malveillante ou un démon Docker compromis.

```mermaid
flowchart LR
    U[Utilisateur] --> W[Angular test-web]
    W --> N[Nginx /api]
    N --> F[AI : filtre administratif]
    F --> A[Identité serveur et permissions]
    A --> D[Admission logique et preuve HMAC]
    A --> T[Admission technique V4]
    D --> DB[(PostgreSQL edupilot_test)]
    T --> DB
    T --> S[Publication atomique]
    T -->|Token + autorisation HMAC brève| R[Runner]
    R --> B[Snapshot et image par digest]
    B --> E[Conteneur Robot enfant]
    E --> APP[Application cible]
    E --> OUT[Résultats]
    R -->|Sceau HMAC| OUT
    OUT -->|Octets vérifiés| W
    R -->|Certification explicite Ed25519| T
```

| Composant | Responsabilité | Limite |
|---|---|---|
| Angular | Saisie métier, états, erreurs, téléchargement vérifié | Champs/en-têtes restent contrôlables par le client |
| Filtre administratif AI | Token pour mutations sous `/api/test-projects` | Pas un RBAC ; ignore les GET |
| Services AI | Permissions, portée, preuves et transitions | Identité concrète actuellement simulée |
| PostgreSQL | Relations, contraintes, transactions, conservation | Superutilisateur capable de contourner les triggers |
| HMAC de conception | Authenticité des preuves déterministes | Symétrique ; pas de non-répudiation publique |
| Vérificateur Ed25519 | Authenticité et admissibilité V4 | Dépend du signataire et de ses observations |
| Runner | Token, anti-rejeu, octets/image, exécution et rapports | Token privilégié ; dépend du démon et du stockage |
| Docker / fichiers | Isolation et volumes | Réseau nommé ≠ pare-feu ; socket ≈ accès au démon |
| Exploitant | Secrets, temps, images, réseau, sauvegardes | Garanties non démontrées par des tests unitaires |

### Index des chemins

Les abréviations des tableaux désignent des chemins réels depuis la racine :

- **AI** : `EduPilot-ai/src/main/java/com/scholarmba/ai/`.
- **RUN** : `EduPilot-robot-runner/src/main/java/com/scholarmba/robotrunner/`.
- **WEB** : `EduPilot-test-web/src/app/`.
- **AIT** : `EduPilot-ai/src/test/java/com/scholarmba/ai/`.
- **RUNT** : `EduPilot-robot-runner/src/test/java/com/scholarmba/robotrunner/`.
- **SQL** : `EduPilot-ai/src/main/resources/db/test-platform/`.

## 3. Identité, authentification et autorisation

### 3.1 Trois mécanismes distincts

| Mécanisme | Preuve apportée | Ne prouve pas |
|---|---|---|
| `X-EduPilot-Admin-Token` | Possession du secret administratif AI | Identité nominative ou permission métier |
| `CurrentActorProvider` / `ProjectAuthorizationService` | Acteur et habilitations fournis côté serveur | Connexion réelle en P3.7 : origine `SIMULATED` |
| `X-Runner-Token` | Possession du secret interservices | Droit métier d’un utilisateur ou certification d’une suite |

`LocalDraftSecurity` est l’implémentation concrète trouvée des deux ports d’identité/autorisation dans AI. Aucun fournisseur OIDC/JWT/SSO de production n’a été identifié pour ce parcours. L’enum `AUTHENTICATED` est un contrat, pas une connexion implémentée.

### 3.2 Filtre administratif

Source : [AdminMutationFilter.java](../EduPilot-ai/src/main/java/com/scholarmba/ai/project/security/AdminMutationFilter.java), `shouldNotFilter`, `doFilterInternal`, `isLocalPreviewOrDraftPost`, `isLocalBusinessValidationPost`, `isLocalCatalogPreparationPost`.

- Périmètre : URI commençant par `/api/test-projects` ; `GET`, `HEAD`, `OPTIONS` ignorés.
- Propriété `edupilot.admin-token`, variable `EDUPILOT_ADMIN_TOKEN`, vide par défaut.
- En-tête exact `X-EduPilot-Admin-Token`, valeur brute UTF-8, sans `Bearer`. `X-Admin-Token` et `Authorization: Bearer` ne satisfont pas ce filtre.
- Comparaison `MessageDigest.isEqual` ; secret configuré vide →503 `ADMIN_API_DISABLED` ; valeur absente/incorrecte →401 `ADMIN_TOKEN_INVALID`.
- Réponse JSON écrite par le filtre avant le contrôleur : aucune exception métier n’est nécessaire pour produire ce refus.

Les exemptions du mock exigent toutes : `edupilot.security.local-mock.enabled=true`, profil `local` présent et profils actifs exclusivement dans `{local,test}`. `test` seul ne suffit pas ; `local,prod` ne convient pas.

POST exacts exemptés sous `/api/test-projects/{p}` :

| Suffixe | Fonction |
|---|---|
| `/test-specifications/previews` | Preview existante |
| `/scenarios/from-preview` | DRAFT associé |
| `/deterministic-previews` | Preview déterministe |
| `/scenarios/from-deterministic-preview` | DRAFT déterministe |
| `/scenarios/{s}/versions/{v}/business-validation` | Validation métier avec permissions serveur |

Chaque segment d’identifiant utilise `[0-9a-fA-F-]{36}` : contrôle de forme, puis conversion UUID en aval. Ancres et méthode exacte excluent routes voisines, suffixes et autres méthodes.

Une exemption distincte permet seulement POST `/robot-catalog/prepare-local`, avec `edupilot.local.catalog-preparation.enabled=true` et les mêmes restrictions de profils. C’est un bootstrap explicite, pas une recertification de découverte.

Préparation de source, publication, exécution, replay, refresh et administration générale du catalogue ne sont pas exemptés par le mock de conception. Une exemption retire la barrière administrative pour une route déterminée, sans retirer les gardes métier.

### 3.3 Identité locale et permissions

Source : [LocalDraftSecurity.java](../EduPilot-ai/src/main/java/com/scholarmba/ai/project/security/LocalDraftSecurity.java), constructeur, `currentActor`, `require` ; `AI/project/security/ProjectAccessGuard.requireAccess`.

Configuration explicite : `edupilot.security.local-mock.enabled`, `actor-id`, `projects`, `permissions` sous le même préfixe. Acteur UUID serveur, allowlists de projets et permissions non vides. Activation hors profils admis → échec de démarrage. Mock désactivé à l’usage →503 `DRAFT_SECURITY_UNAVAILABLE`. Acteur/projet/permission non admis →403 `PROJECT_PERMISSION_DENIED`.

Permissions : `PROJECT_ACCESS`, `CREATE_DRAFT`, `VALIDATE_SCENARIO`, `PREPARE_ROBOT_SOURCE`, `PUBLISH_SCENARIO`, `EXECUTE_SCENARIO`.

P3.7 accorde seulement `PROJECT_ACCESS,CREATE_DRAFT,VALIDATE_SCENARIO` au projet de démonstration configuré. Le token admin n’ajoute aucune permission technique. Une utilisation en production demande un vrai adaptateur d’identité/autorisation, pas un élargissement du mock.

### 3.4 Entrées d’identité interdites

Les contrôleurs concernés de capacités, Preview et préparation rejettent les en-têtes `X-*` contenant `actor`, `user`, `author`, `permission` ou `role`, sauf l’en-tête administratif reconnu : 400 `CLIENT_IDENTITY_FORBIDDEN`. Les DTO déterministes et de validation utilisent `@JsonAnySetter` pour refuser les champs inconnus : `CLIENT_FIELD_FORBIDDEN`.

Cela empêche l’injection d’acteur/permission/preuve dans ces contrats ; ce n’est pas un filtre global de tous les contrôleurs.

### 3.5 Matrice des routes et limites historiques

`P=/api/test-projects/{p}` ; `V=P/scenarios/{s}/versions/{v}`.

| Route | Permission principale | Admission | Barrière admin |
|---|---|---|---|
| GET `P/robot-catalog/design-eligibility` | PROJECT_ACCESS | Logique | Non |
| GET `P/deterministic-capabilities` | PROJECT_ACCESS + CREATE_DRAFT | Logique et registre fermé | Non |
| POST `P/deterministic-previews` | PROJECT_ACCESS + CREATE_DRAFT | Logique + HMAC schéma 2 | Sauf mock autorisé |
| POST `P/scenarios/from-deterministic-preview` | Idem | Preuve, reconstruction et consommation | Sauf mock autorisé |
| GET `V/business-validation/content` | PROJECT_ACCESS | Logique pour schéma 2 | Non |
| POST `V/business-validation` | PROJECT_ACCESS + VALIDATE_SCENARIO | Preuve, contenu courant, idempotence | Sauf mock autorisé |
| POST `V/robot-source` | PROJECT_ACCESS + PREPARE_ROBOT_SOURCE | Validation métier + V4 | Oui |
| POST `V/publish` | PROJECT_ACCESS + PUBLISH_SCENARIO pour le parcours déterministe | Source approuvée + V4 | Oui |
| POST `V/executions` | PROJECT_ACCESS + EXECUTE_SCENARIO pour l’admission déterministe | Publication + V4 | Oui |
| GET `V/provenance`, `V/preparation-audits` | PROJECT_ACCESS et portée | Archive vérifiée | Non |
| GET `P/robot-catalog/eligibility` | Pas de garde d’identité équivalente dans ce contrôleur | Technique | Non |

Les anciens schémas/contrats IA conservent leurs exigences techniques, y compris pour leur validation métier.

Angles morts à ne pas masquer : GET liste/détail des projets et plusieurs GET administratifs du catalogue n’ont pas les mêmes gardes métier que les lectures versionnées protégées. Les lectures d’environnements utilisent `ProjectAccessGuard`. Les routes `/api/robot-scenarios/generate` et `/api/robot-executions` sont hors du préfixe du filtre ; les lectures legacy d’exécution/rapports n’ont pas la même autorisation courante par projet. Ignorer les GET dans un filtre ne prouve pas leur autorisation ailleurs.

**Tests :** `AdminMutationFilterTest`, `LocalDraftSecurityTest`, `ProjectAccessGuardTest`, `LogicalDesignWorkflowTest`. Ils prouvent des règles ciblées, pas un audit de toutes les routes exposées. **Vérification proposée :** ateliers A, B et F (§15).

## 4. Cryptographie, clés et durées

### 4.1 Rôle des primitives

| Primitive | Usage réel | Limite |
|---|---|---|
| SHA-256 | Sources, ressources, manifeste, contenu/commande, rapports ; `PreviewCodec.hash` | Un attaquant modifiant contenu et référence peut recalculer un hash |
| HMAC-SHA256 de conception | `DeterministicPreviewCodec.authenticate` / `verify` | Résiste à une réécriture DB sans clé, pas à un backend détenteur de la clé compromis |
| Ed25519 | `ResourceCertificationService.certify`, `CertificationVerifier.verify` | Authentifie une observation physique, pas le comportement futur d’un code |
| HMAC de demande Runner | `VerifiedRequestSignature` et autoriseur | Dépend du token partagé et du stockage anti-rejeu |
| HMAC de résultats | `ReportIntegrityService` | Authentifie le sceau ; ne rend pas un HTML inoffensif |

SHA-256 et HMAC-SHA256 produisent chacun 32 octets, souvent représentés par 64 caractères hexadécimaux. `integrity_hash` est un HMAC pour la preuve déterministe, malgré son nom. Les hashes d’audits métier produits par `PreviewCodec` restent non secrets.

`AI/robot/preview/DeterministicPreviewCodec` trie propriétés et clés de map, sérialise les dates en texte et refuse les propriétés inconnues au décodage. Le HMAC porte sur le JSON canonique UTF-8. L’attestation Ed25519 signe un autre JSON canonique sans sa signature. La demande Runner utilise des champs UTF-8 préfixés par longueur et des ressources triées. Ces formats ne sont pas interchangeables.

### 4.2 Configuration HMAC de conception

| Propriété Spring | Variable déclarée dans `EduPilot-ai/src/main/resources/application.yml` |
|---|---|
| `edupilot.robot.deterministic-preview.integrity-key-id` | `DETERMINISTIC_PREVIEW_INTEGRITY_KEY_ID` |
| `edupilot.robot.deterministic-preview.integrity-key` | `DETERMINISTIC_PREVIEW_INTEGRITY_KEY` |
| `edupilot.robot.deterministic-preview.integrity-previous-keys` | `DETERMINISTIC_PREVIEW_INTEGRITY_PREVIOUS_KEYS` |

Défauts vides. `requireKey()` exige ID non vide après trim et clé active d’au moins 32 octets UTF-8 ; sinon 503 `DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE`. La clé active est une chaîne UTF-8 brute, **pas décodée Base64**. La longueur ne prouve pas l’entropie : le provisionnement doit utiliser un aléa cryptographique.

Anciennes clés : liste `id=Base64URL(octets-exacts-ancienne-cle)`, séparée par virgules. IDs anciens `[A-Za-z0-9._-]{1,64}`, décodage d’au moins 32 octets, pas de doublons ; configuration incorrecte → échec de construction. Conserver les octets de l’ancienne chaîne active, pas une autre interprétation de son encodage. Clé inconnue → preuve non vérifiable, `DETERMINISTIC_PREVIEW_KEY_UNKNOWN`.

Rotation : nouvel ID pour les nouvelles preuves, anciennes clés conservées pour les archives. Aucune resignature ou migration silencieuse. HMAC est symétrique : il n’offre pas de non-répudiation publique.

### 4.3 Trois horloges distinctes

| Objet | Défaut source | Effet |
|---|---|---|
| Preview non consommée | `edupilot.robot.preview.ttl:PT10M` | Consommation initiale expirée refusée |
| Attestation V4 émise par Runner | `ROBOT_CERTIFICATION_TTL:15m` | Expiration interdit une nouvelle admission technique |
| Autorisation d’exécution vérifiée | `ROBOT_VERIFIED_AUTHORIZATION_TTL:30s` | Durée brève jusqu’à admission/capture, pas durée du test |

L’admission AI conserve cinq secondes de marge avant expiration V4. Le Runner tolère au plus cinq secondes d’avance de `issuedAt` ; le vérificateur V4 AI au plus soixante secondes pour `verifiedAt` futur.

Le vérificateur AI vérifie dates signées et expiration, mais ne réimpose pas un plafond indépendant de quinze minutes à `expiresAt - verifiedAt`. Ce TTL est la politique de l’émetteur configuré ; la confiance inclut donc le Runner et sa clé.

`verifyConsumed` conserve les liaisons historiques sans réappliquer le TTL d’une Preview non consommée. Chaque nouvelle décision applique cependant son admission courante.

**Tests :** `DeterministicPreviewProofVerifierTest`, `CertificationVerifierTest`, `VerifiedRequestAuthorizerTest`, `ReportIntegrityServiceTest`. **Vérification proposée :** C, D, F ; ne jamais afficher une clé pour vérifier un HMAC.

## 5. Catalogue : logique, activation et certification

### 5.1 Admission logique et obsolescence

Sources : [DesignCatalogService.java](../EduPilot-ai/src/main/java/com/scholarmba/ai/robot/catalog/project/DesignCatalogService.java), `loadRequiredForDesign` ; `AI/robot/catalog/project/LogicalCatalogSnapshot.java` ; `AI/robot/catalog/admin/controller/DesignCatalogEligibilityController.eligibility`.

Le service utilise `REPEATABLE_READ`, sans dépôt de certifications ni client externe :

1. Projet existant, actif et configuré pour Robot.
2. Projet/version du contexte cohérents.
3. Validation logique persistée, à la version de configuration courante.
4. `design_enabled=true` et validation logique courante sans erreur.
5. Snapshot cohérent, ressources et mots-clés actifs non vides.

Le snapshot logique trie ressources et mots-clés par leurs ordres/identifiants, contient profil, déclarations et arguments, exclut activation technique et SHA physiques. L’adaptateur de mapping ne fabrique pas de validation physique : indicateurs physiques faux et SHA nuls.

GET `/api/test-projects/{p}/robot-catalog/design-eligibility` exige `PROJECT_ACCESS`, retourne 200 `DESIGN_READY` ou 409 avec diagnostic. Les erreurs d’identité peuvent intervenir avant ce 409.

| Diagnostic | Cause |
|---|---|
| `CATALOG_PROJECT_INACTIVE` | Projet inactif |
| `CATALOG_PROJECT_ROBOT_NOT_CONFIGURED` | Projet non configuré pour Robot |
| `CATALOG_VALIDATION_MISSING` | Validation logique non persistée |
| `CATALOG_VALIDATION_OBSOLETE` | Version validée différente de la configuration actuelle |
| `CATALOG_DESIGN_DISABLED` | Admission de conception désactivée |
| `CATALOG_CONFIGURATION_INVALID` | Erreur logique ou catalogue actif vide/absent |
| `CATALOG_PROJECT_MISMATCH` | Portée ou version du snapshot incohérente |

Exemple : configurationVersion 4 et catalogue validé en 3 → `CATALOG_VALIDATION_OBSOLETE`, même avec un ancien HMAC intact. Le compteur reste commun aux métadonnées du projet et au catalogue ; toute mutation qui l’incrémente peut donc imposer une nouvelle validation logique. La séparation de ces compteurs n’est pas implémentée. La validation logique explicite ne nécessite pas le Runner, mais son endpoint administratif reste protégé.

### 5.2 États distincts

```mermaid
flowchart TD
    C[Catalogue configuré] --> L{Validation logique courante ?}
    L -->|non| O[Conception refusée : absente / obsolète / invalide]
    L -->|oui et design_enabled| D[DESIGN_READY]
    D --> P[Preview / DRAFT / validation métier schéma 2]
    C --> A{Activation technique ACTIVE ?}
    A --> V{V4 : signature, dates, portée, image et preuves physiques ?}
    V -->|valides| T[ELIGIBLE : admission technique]
    V -->|invalides| X[Technique refusée, par exemple expiration]
    T --> S[Source / publication / admission exécution]
```

Ces décisions ne forment pas un nouvel enum unique en base. `ACTIVE` décrit l’activation ; `ELIGIBLE` est le statut technique positif de l’API ; `EXECUTABLE` est notamment un libellé de présentation de cette disponibilité. `DESIGN_READY` ne garantit aucune disponibilité physique.

Une certification expirée peut coexister avec `DESIGN_READY`. Une ancienne activation ne répare jamais une validation logique obsolète. GET `/robot-catalog/eligibility` évalue l’admission technique sans recertification automatique.

### 5.3 Découverte et mapping fermés

`AI/robot/specification/DeterministicCapabilityDiscoveryService.available` exige `PROJECT_ACCESS` et `CREATE_DRAFT`. Il annonce uniquement les bindings de `RobotCapabilityRegistry` compatibles avec un mot-clé unique, sa signature et ses valeurs. Les routes annoncées passent également par `RobotPlanValidator`.

`DeterministicScenarioMappingService` et `DeterministicRobotPlanAssembler` résolvent les capacités côté serveur. Le navigateur transmet des capacités métier et paramètres, pas du source exécutable ni un catalogue de confiance. Le DTO impose notamment 1 à 25 étapes et des tailles bornées ; les champs inconnus sont refusés.

Menaces : mots-clés/arguments arbitraires, routes non autorisées, capacités inventées, catalogue d’un autre projet. Limite : un registre fermé ne prouve pas l’innocuité du corps des ressources référencées.

### 5.4 Certification physique explicite V4

Sources AI : `robot/catalog/certification/RobotCatalogCertificationService.certify`, `CertificationVerifier.verify`, `CertifiedCatalogEligibilityService.evaluate`, `RobotCatalogPhysicalProofService.apply`, `RunnerCertificationClient`.

Sources Runner : `service/ResourceCertificationService.certify`, `docker/DockerResourceVerifier` et [verify_robot_resources.py](../EduPilot-web/e2e/tools/verify_robot_resources.py).

```mermaid
sequenceDiagram
    participant O as Opérateur autorisé
    participant AI
    participant DB as PostgreSQL
    participant R as Runner
    participant V as Vérificateur isolé
    O->>AI: Certification explicite + version attendue
    AI->>DB: Lire manifeste et configuration
    AI->>AI: Nonce aléatoire 32 octets
    AI->>R: Demande avec X-Runner-Token
    R->>V: Analyser les ressources
    V-->>R: SHA, imports, mots-clés et arguments
    R->>R: Signature Ed25519 + expiration
    R-->>AI: Attestation signée
    AI->>AI: Vérifier signature, identité, nonce, manifeste, dates
    AI->>DB: Verrouiller et recontrôler version/manifeste
    AI->>DB: Persister attestation et preuves physiques contrôlées
```

L’appel externe n’est pas effectué sous de longs verrous SQL ; le contexte est revérifié avant écriture. Le nonce lie demande et réponse ; la base impose l’unicité `(runner_id, nonce)` et celle du hash d’attestation.

AI charge une clé publique Ed25519 X.509 DER depuis fichier ou Base64. Runner signe avec une clé privée PKCS#8 DER. Le vérificateur exige Runner, key ID et digest d’image attendus, projet, version, nonce, manifeste et périmètre des résultats signés. Une signature correcte sur un autre contexte reste refusée.

`CertifiedCatalogEligibilityService` revérifie JSON signé, hash, colonnes redondantes, projet/version, activation, manifeste, expiration et preuves physiques. Il gère la précision microseconde PostgreSQL sans remplacer les dates originales du JSON signé. SHA physiques et dates d’observation doivent être compatibles avec l’attestation.

Le bouton de préparation locale est explicite et peut demander un Runner. `RUNNER_UNAVAILABLE` décrit une indisponibilité : il ne prouve pas que le Runner est volontairement désactivé. La découverte ne doit pas tenter de réparer automatiquement une certification.

Les opérations d’administration sont séparées dans `ProjectRobotCatalogAdminController` : POST `/validate` (`validateAndRemember`), `/activate`, `/deactivate`, `/certify`, `/physical-proof` (`applyPhysicalProof`), sous le préfixe du catalogue. Les commandes versionnées portent une version attendue ; une mutation concurrente ne doit pas être acceptée comme si le catalogue était inchangé. GET `/validation` examine la logique sans remplacer POST `/validate`, qui mémorise explicitement la validation. Les mises à jour de profil, associations, mots-clés et signalements de changement de contenu passent par `ProjectRobotCatalogAdminService` et ses dépôts ; elles ne constituent pas une attestation physique.

Configuration V4 réelle, sans valeurs de clés :

| Propriété Spring | Variable d’environnement | Rôle |
|---|---|---|
| AI `edupilot.robot.certification.runner-id` | `ROBOT_CERTIFICATION_RUNNER_ID` | Signataire attendu |
| AI `edupilot.robot.certification.image-digest` | `ROBOT_CERTIFICATION_IMAGE_DIGEST` | Image attendue |
| AI `edupilot.robot.certification.key-id` | `ROBOT_CERTIFICATION_KEY_ID` | Identifiant de clé de confiance |
| AI `edupilot.robot.certification.public-key-file` / `public-key` | `ROBOT_CERTIFICATION_PUBLIC_KEY_FILE` / `ROBOT_CERTIFICATION_PUBLIC_KEY` | Clé publique depuis fichier ou Base64 |
| Runner `robot-runner.runner-id` / `image-digest` | `ROBOT_RUNNER_ID` / `ROBOT_RUNNER_IMAGE_DIGEST` | Identité de l’émetteur et image attestée |
| Runner `robot-runner.signing-key-id` | `ROBOT_RUNNER_SIGNING_KEY_ID` | ID de signature |
| Runner `robot-runner.signing-private-key-file` / `signing-private-key` | `ROBOT_RUNNER_SIGNING_PRIVATE_KEY_FILE` / `ROBOT_RUNNER_SIGNING_PRIVATE_KEY` | Clé privée, réservée au signataire |
| Runner `robot-runner.certification-ttl` | `ROBOT_CERTIFICATION_TTL` | Durée d’émission, défaut 15 minutes |

Les déclarations sont dans les `src/main/resources/application.yml` des deux modules, `AI/robot/catalog/certification/CertificationProperties.java` et `RUN/config/RobotRunnerProperties.java`. Modifier ces propriétés change la confiance ou les dates émises ; ce n’est pas une opération de diagnostic à effectuer pour contourner un refus.

### 5.5 Portée réelle du parseur

Le script analyse l’AST Robot sans exécuter les mots-clés ni importer leurs bibliothèques pendant ce contrôle. Il vérifie SHA des octets, imports Resource transitifs, cycles, chemins/symlinks, déclarations et arguments, doublons. Seul `Library Browser` est autorisé ; imports Variables et imports avec variables sont interdits. Limites : 64 fichiers, 1 Mio par fichier et profondeur 12.

Cela **ne prouve pas que tous les corps de mots-clés sont sans effet dangereux**. Robot possède BuiltIn et appels dynamiques. Revue des ressources de confiance et isolation d’exécution restent nécessaires. Une certification identifie des octets selon une politique, pas un programme formellement prouvé inoffensif.

**Tests :** `DesignCatalogServiceTest`, `ProjectRobotCatalogValidationServiceTest`, `CertifiedCatalogEligibilityServiceTest`, `CertificationVerifierTest`, `RobotCatalogCertificationServiceTest`, `RobotCatalogPhysicalProofServiceTest`, `ResourceCertificationServiceTest`, `test_verify_robot_resources.py`. **Vérifications proposées :** B, D, F ; aucun POST de certification n’est nécessaire pour lire le diagnostic.

## 6. Preview, preuve logique et DRAFT

### 6.1 Flux sans Runner ni Ollama

```mermaid
sequenceDiagram
    participant W as Angular
    participant A as Filtre et identité AI
    participant S as Services déterministes
    participant DB as PostgreSQL
    W->>A: GET design-eligibility / deterministic-capabilities
    A->>S: Identité et permissions serveur
    S->>DB: Catalogue logique courant
    S-->>W: DESIGN_READY et capacités
    W->>A: POST deterministic-previews : champs métier
    A->>S: Exemption exacte + PROJECT_ACCESS / CREATE_DRAFT
    S->>S: Mapping, assemblage, snapshot, HMAC schéma 2
    S->>DB: Persister Preview
    S-->>W: previewId et reçu
    W->>A: POST scenarios/from-deterministic-preview
    A->>S: Identité et permissions
    S->>DB: Verrous projet, ressources, Preview
    S->>S: HMAC, acteur, TTL et reconstruction
    S->>DB: Scénario + DRAFT + provenance + consommation atomiques
    S-->>W: Identifiants scénario/version
    Note over S,DB: Aucun appel Runner ou Ollama
```

### 6.2 Fabrication et vérification de la preuve

`AI/robot/preview/DeterministicPreviewService.create` réutilise `RobotPlanPreviewService.authorize`, charge l’admission logique, mappe et assemble ; il verrouille le contexte prévu et recontrôle version/hash avant persistance.

`DeterministicPreviewEvidence` schéma 2 contient identifiant, projet, acteur/origine, dates, mode `DETERMINISTIC`, intention/étapes, versions de registre/règles, mapping/assemblage, catalogue logique canonique et key ID. Les champs de certification physique y sont nuls.

`DeterministicPreviewProofVerifier.verify` contrôle schéma, liaisons d’identifiants/acteur, clé, HMAC, mode, dates et absence de consommation. `DeterministicPreviewSemanticValidator.validate` reconstruit les résultats avec les règles serveur et compare snapshot/version/hash. Pour schéma 2, il exige la cohérence des champs physiques absents sans consulter une certification courante.

Un attaquant DB seul ne peut pas remplacer preuve et hash par un HMAC valide. Un plan différent de l’intention signée échoue à la reconstruction. Un backend compromis possédant la clé peut cependant signer ; le HMAC n’est pas une approbation humaine.

### 6.3 Consommation, source absente et idempotence

`DeterministicDraftScenarioCreationService.create` impose l’ordre de verrous projet → ressources partagées → Preview, contrôle l’auteur, la preuve, les dates et la sémantique, puis écrit scénario, version, provenance et consommation dans une même transaction.

Le DRAFT peut avoir `robot_source` et SHA nuls. V9 autorise cette paire nulle seulement en DRAFT : conception n’est pas préparation technique.

La répétition identique d’une consommation terminée retrouve le résultat, même après expiration ; une commande différente sur la même Preview produit un conflit. Ce retour ne crée pas de nouveau DRAFT avec une Preview expirée.

### 6.4 Compatibilité et archives

Le schéma 1 déterministe conserve ses exigences de certification et son JSON canonique ; `logicalCatalog` absent est exclu via `NON_NULL`, pour préserver les anciens MAC. Aucune resignature implicite. Les anciennes preuves IA utilisent leurs structures propres et certains hashes de `PreviewCodec` non authentifiés ; elles ne doivent pas être assimilées au HMAC schéma 2.

`AI/robot/scenario/provenance/ScenarioProvenanceService.read` exige `PROJECT_ACCESS`, vérifie portée, liaisons, HMAC déterministe et plan. Une archive reste lisible après expiration/obsolescence, sans certification courante ni réécriture de preuve. Son utilisation pour une nouvelle décision demeure soumise à l’admission correspondante.

Le reçu distingue notamment `DETERMINISTIC` et `HISTORICAL`, avec mode et assemblage ; il ne publie pas directement toute la preuve ni son numéro de schéma comme vérification cryptographique cliente. Le schéma stocké peut être constaté par une sélection SQL restreinte (§15-D).

**Tests :** `DeterministicPreviewServiceTest`, `DeterministicPreviewProofVerifierTest`, `DeterministicPreviewSemanticValidatorTest`, `DeterministicDraftScenarioControllerTest`, `ScenarioProvenanceServiceTest`, `LogicalDesignWorkflowTest`. **Vérification proposée :** C, D, F.

## 7. Validation métier, préparation et publication

### 7.1 Validation métier

Angular appelle POST `V/business-validation`. Backend : `AI/robot/scenario/preparation/ScenarioPreparationController.validate` → `ScenarioBusinessValidationService.validate`. Le contrat contient `expectedContentHash` (64 hex) et `idempotencyKey` (128 caractères maximum).

Flux : filtre → identité serveur → `PROJECT_ACCESS` et `VALIDATE_SCENARIO` → `DeterministicScenarioVerifier.verifyForBusiness` → preuve et contenu DRAFT courants → hash présenté à la revue → idempotence → recontrôle du catalogue → insertion de décision/audit.

Pour schéma 2, vérification HMAC, reconstruction et admission logique suffisent. Pour les contrats schéma 1/IA historiques, les exigences V4 existantes restent actives. Idempotence par projet/acteur/clé ; une autre commande avec la même clé est un conflit.

`ScenarioBusinessValidationService.review` sert GET `V/business-validation/content`. La lecture d’une archive ne permet pas d’approuver un catalogue obsolète. L’empreinte de l’audit métier est SHA-256, pas un HMAC autonome résistant à un administrateur DB capable de réécrire l’ensemble.

### 7.2 Préparation de source

`ScenarioPreparationController.prepare` → `ScenarioSourcePreparationService.prepare`, POST `V/robot-source` avec `validationId` et `expectedContentHash`.

Exige `PROJECT_ACCESS`, `PREPARE_ROBOT_SOURCE`, vérification technique `DeterministicScenarioVerifier.verify` avec V4, approbation liée au contenu, régénération serveur. L’audit conserve SHA/taille, version du générateur et hash de certification.

La source est persistée, pas publiée ni exécutée. La preuve logique demeure intacte ; une décision technique supplémentaire ne transforme pas rétroactivement sa signature.

### 7.3 Publication durable

Route : `AI/robot/scenario/controller/RobotScenarioManagementController.publish`, POST `V/publish`, corps arbitraire refusé ; délégation au service de gestion puis au parcours adapté. Pour le déterministe : `AI/robot/scenario/publication/ScenarioPublicationService.publish`.

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> RESERVED: Permissions, approbation, source et V4
    RESERVED --> ARTIFACT_READY: Écriture atomique et relecture
    ARTIFACT_READY --> PUBLISHED: Recontrôle et transaction finale
    PUBLISHED --> PUBLISHED: Retour idempotent et contrôle artefact
```

`RESERVED` et `ARTIFACT_READY` sont des états de l’opération durable, pas de nouveaux statuts SQL de la version, qui reste DRAFT/PUBLISHED. Réservations/transitions utilisent des transactions dédiées `REQUIRES_NEW`. L’I/O d’artefact est hors transaction SQL ; comparaison à la source régénérée/auditée et recontrôles V4 encadrent les transitions. V11 relie opération et version par contraintes/triggers différés.

Le port `AI/robot/service/RobotSuiteStorage` est implémenté par `RobotSuitePublisher` : nom stable sûr, pas de traversée/symlink de racine, verrou JVM et fichier interprocessus, fichier temporaire POSIX 0644, fsync, déplacement atomique obligatoire, relecture des octets. Fichier existant divergent → conflit ; pas de repli vers un déplacement non atomique. 0644 n’assure pas la confidentialité face aux autres utilisateurs locaux : la racine et le volume restent à protéger.

Une publication déjà terminée peut être retournée idempotemment après expiration V4 après contrôle artefact/métadonnées. Ce n’est pas une nouvelle publication, et cela n’exempte pas une nouvelle exécution de son admission courante.

### 7.4 Lecture des audits

`AI/robot/scenario/audit/ScenarioPreparationAuditService.read`, GET `V/preparation-audits`, contrôle portée, hashes de décisions/commandes et cohérence de source. Ni génération ni recertification.

Ce lecteur utilise `REPEATABLE_READ` et des verrous partagés. Un GET métier sans mutation n’équivaut donc pas toujours à une transaction PostgreSQL `READ ONLY` : ne pas changer ses transactions sur la seule base du verbe HTTP.

**Tests :** `ScenarioPreparationServiceTest`, `ScenarioPreparationAuditServiceTest`, `ScenarioPublicationServiceTest`, `RobotSuitePublisherTest`, `RobotSuiteStorageArchitectureTest` ; variantes PostgreSQL pour les garanties SQL. **Vérification proposée :** C, D, F. Une validation métier n’est pas une exécution réussie.

## 8. Admission d’exécution, Runner et anti-rejeu

### 8.1 Admission AI et ambiguïtés

`AI/robot/scenario/execution/ScenarioExecutionAdmissionService.admit` exige accès projet et `EXECUTE_SCENARIO`, puis `DeterministicScenarioVerifier.verifyPublished` : source SHA/taille, audits de génération/préparation, approbation, réservation de publication, dates et champs, octets de l’artefact, ressources et image certifiée. La validité technique doit être courante même si la publication est ancienne.

`VersionedRobotExecutionService.start` réserve l’exécution idempotemment avant l’appel Runner. Une réponse perdue peut produire `UNKNOWN` : impossible de conclure que Robot n’a rien exécuté. Pas de retry automatique de cette demande ambiguë. Le replay est une nouvelle exécution liée à l’ancienne, admise selon ses contrôles et états autorisés.

`VersionedRobotExecutionController` protège lectures, historique, rapports et refresh par accès au projet ; portée des dépôts, pagination et tri sont aussi contrôlés.

### 8.2 Bifurcation historique à connaître

Dans `VersionedRobotExecutionService`, une provenance déterministe utilise l’admission stricte et `runner.startVerified`. Une version historique sans cette provenance peut suivre `runner.start`. Une URL versionnée ne prouve donc pas, seule, l’usage du bundle vérifié.

Le service legacy AI refuse les noms réservés `scenario-[0-9a-f]{32}.robot` et les références de publication déterministe identifiées en base. Le contrôleur Runner ancien refuse aussi ce motif. Cela évite le rejeu direct d’un artefact déterministe par l’ancien chemin, sans transformer toute l’API legacy en admission V4.

Le détenteur du token Runner possède une capacité privilégiée d’accès aux API anciennes. En production, inventorier puis isoler/supprimer les surfaces inutiles.

### 8.3 Authentification et autorisation courte

Sources : `AI/robot/execution/client/RestTemplateRobotRunnerClient`, `VerifiedRequestSignature` des deux modules ; `RUN/config/SharedTokenAuthenticationFilter` ; `RUN/service/VerifiedRequestAuthorizer.authorizeAndConsume`.

Le filtre Runner exige `X-Runner-Token` et compare ses octets ; configuration token non vide, sans garantie d’entropie minimale. POST `/api/executions/verified` demande aussi un HMAC de schéma 1 liant UUID d’autorisation, dates, suite/hash/octets, ressources, image et base URL. Le Runner vérifie MAC, dates et TTL maximal.

Le schéma 1 de cette autorisation n’est pas le schéma 1 de preuve Preview : protocoles différents.

Anti-rejeu : création atomique `CREATE_NEW` d’un marqueur `.verified-authorizations/{uuid}`, sans suivi de liens, fsync fichier/répertoire, POSIX 0600/0700. Une seule consommation concurrente ; persistance nécessaire aux redémarrages. Perte du volume = perte d’historique ; réplicas à volumes séparés ≠ anti-rejeu global. Une architecture distribuée nécessite une coordination atomique partagée.

### 8.4 Octets immuables et image

`RUN/service/DockerExecutionImageVerifier.requireExecutableCertifiedImage` exige nom@digest égal à la référence certifiée et présence dans les `RepoDigests` Docker ; tags seuls et incohérences sont refusés.

`VerifiedBundleSnapshotter.capture` intervient avant la file : chemins/doublons/profondeur/tailles contrôlés, fichiers réguliers sans symlinks, descripteurs relatifs via `SecureDirectoryStream`, tailles/hashes/attributs/fileKey stables, deadline. Le bundle capture les octets, sans dépendre d’entrées montées mutables après admission.

Défauts : 64 ressources, bundle 4 Mio, profondeur 12. `SecureFilesystemCompatibilityVerifier` vérifie les capacités du stockage au démarrage, sans repli permissif. Le bootstrap Python enfant revalide bundle et délais avant Robot. L’expiration pendant l’attente peut empêcher le lancement ; trente secondes d’autorisation ne sont pas une durée maximale de test déjà admis.

### 8.5 Restrictions des conteneurs enfants

Sources : `RUN/docker/DockerRobotExecutor.executeVerified`, `DockerResourceVerifier`.

| Restriction construite | Vérificateur physique | Robot |
|---|---|---|
| UID | 1000 | 1000 |
| Rootfs | Lecture seule | Lecture seule |
| Capabilities / élévation | Drop ALL, no-new-privileges | Drop ALL, no-new-privileges |
| Réseau | none | Réseau cible configuré |
| PID / CPU / mémoire | 64 / 0,5 / 256 Mio | 256 / 1,5 / 1 Gio |
| tmpfs | 32 Mio | `/tmp` 128 Mio, noexec/nosuid |
| Mémoire partagée | Selon commande de vérification | 512 Mio |
| Entrées | Ressources RO | Bundle stdin pour voie vérifiée |
| Sorties | Résultat de vérification | Répertoire propre à l’exécution |

Ces valeurs décrivent les commandes construites, pas une observation du noyau déployé. La voie historique monte suites/ressources RO ; la voie vérifiée capture les octets.

`RUN/service/RobotExecutionService` borne concurrence, file vérifiée (liée à `maxConcurrentExecutions * 5`), timeout (cinq minutes par défaut) et logs (262144 octets). Le code de sortie du processus contribue au statut ; `output.xml` seul ne suffit pas.

**Tests :** `ScenarioExecutionAdmissionServiceTest`, `VersionedRobotExecutionServiceTest`, `VerifiedRequestAuthorizerTest`, `VerifiedBundleSnapshotterTest`, `VerifiedRobotExecutionServiceTest`, `DockerExecutionImageVerifierTest`, `DockerRobotExecutorTest`, `DockerResourceVerifierTest`. Les mocks prouvent les commandes, pas l’isolation du démon. `DockerVerifiedExecutionIntegrationTest` est opt-in via `edupilot.verified-docker=true` ; non exécuté ici.

## 9. Rapports : intégrité, accès et contenu actif

`RUN/service/ReportIntegrityService` écrit `.edupilot-result-integrity.json` à la fin : HMAC avec le token Runner, exécution/état terminal/dates/code de sortie, SHA et tailles des rapports. Écriture atomique. `recoveredExecution` exige une preuve terminale vérifiée ; `verifiedReport` exige type fermé, fichier régulier sans suivi de lien, taille bornée (16 Mio par défaut), sceau et octets cohérents.

Une erreur de scellement peut rendre le rapport indisponible ; il ne faut pas promettre une trace détaillée de log pour chacun de ces cas. AI compare ensuite ses métadonnées persistées aux octets.

[verified-report.ts](../EduPilot-test-web/src/app/features/versioned-executions/verified-report.ts), `verifyReportBlob`, utilise WebCrypto SHA-256 et taille avant téléchargement. Sans `crypto.subtle`, refus `REPORT_DIGEST_UNAVAILABLE` plutôt que contournement.

```mermaid
flowchart LR
    F[Rapports terminaux] --> H[Runner : hashes et tailles + HMAC]
    H --> R[Runner : vérification à la lecture]
    R --> A[AI : portée et métadonnées / octets]
    A --> W[Angular : taille + SHA WebCrypto]
    W --> D[Téléchargement]
```

L’Angular ne vérifie pas le HMAC secret : sa comparaison SHA ne résiste pas à un backend malveillant remplaçant octets et métadonnées. TLS reste nécessaire.

La vue versionnée n’injecte pas ces rapports en `innerHTML`/iframe. La vue historique `WEB/features/scenarios/scenarios.component.ts` emploie `window.open` sur le HTML, et le contrôleur legacy peut le servir `inline`. `noopener,noreferrer` protège la relation entre onglets, pas l’autorité d’un document actif sur la même origine. Nginx test-web ne définit pas de CSP dédiée.

Un rapport authentique peut contenir du JavaScript et des données sensibles. Production : origine séparée, téléchargement, CSP/sandbox, autorisations, rétention et chiffrement à qualifier. Ne pas ouvrir automatiquement du HTML pendant une vérification d’intégrité.

Le token Runner sert au transport, aux HMAC d’autorisation et aux sceaux de résultats. Aucun trousseau d’anciennes clés analogue à celui de conception n’est démontré pour ces sceaux ; une rotation brute peut casser la récupération d’anciens rapports. Concevoir cette rotation séparément, sans réutiliser HMAC de conception ou clé privée V4.

**Tests :** `RUNT/service/ReportIntegrityServiceTest`, `VersionedRobotExecutionServiceTest`, `WEB/features/versioned-executions/versioned-execution.spec-runner.ts`. Ils ne constituent pas une analyse XSS exhaustive. **Vérification proposée :** E, F.

## 10. PostgreSQL, migrations et audit

### 10.1 Défense relationnelle

FK composites, unicités, checks et triggers évitent rattachement interprojet, doubles effets et incohérences même en présence d’un bug applicatif. Ils ne remplacent ni permissions ni HMAC. Flyway cible `edupilot_test` et le répertoire SQL du §2. La présence d’une migration ne prouve pas son application. Ne pas utiliser `repair` pour masquer une divergence de checksum.

| Version / fichier dans SQL | Garantie / évolution |
|---|---|
| `V1__create_test_projects.sql` | Projets/environnements et version de configuration |
| `V2__create_project_robot_catalog.sql` | Ressources/associations/mots-clés/arguments/profil ; chemins/formats/ordres/types bornés |
| `V3__add_robot_catalog_lifecycle.sql` | Validation/activation avec dates et versions ; preuve physique avec SHA |
| `V4__create_robot_resource_certifications.sql` | FK projet, unicités nonce/Runner et hash d’attestation, dates cohérentes |
| `V5__create_robot_scenario_persistence.sql` | Scénarios/versions/exécutions/rapports ; FK de portée ; immutabilité publiée |
| `V6__harden_versioned_robot_execution_idempotency.sql` | Clé unique par projet, ambiguïté et états terminaux |
| `V7__fix_robot_report_reference_constraint.sql` | Correction de contrainte de référence de rapport |
| `V8__add_robot_execution_replay_origin.sql` | Origine de replay même projet, pas soi-même, index |
| `V9__add_deterministic_draft_previews.sql` | Preview/provenance JSON objet ; consommation et FK cohérentes ; paire source/SHA nullable seulement en DRAFT |
| `V10__add_business_validation_and_source_preparation.sql` | Audits liés au projet/version et triggers d’immutabilité |
| `V11__add_durable_robot_publication.sql` | Réservation et contraintes différées publication/version |
| `V12__allow_ambiguous_robot_execution_without_start_time.sql` | UNKNOWN terminé sans heure de début connue possible |
| `V13__separate_catalog_design_admission.sql` | Admission logique explicite `design_enabled` |

### 10.2 Portée exacte de V13

[Migration V13](../EduPilot-ai/src/main/resources/db/test-platform/V13__separate_catalog_design_admission.sql) : ajout de `design_enabled BOOLEAN NOT NULL DEFAULT FALSE`, puis TRUE pour profils `catalog_configured` et `resources_configured`, avec `activated_at`, `validated_at` non nuls et version validée égale à celle du projet.

Le backfill ne vérifie pas une nouvelle signature V4, n’allonge pas de date et ne convertit pas les preuves en schéma 2. Il modifie un attribut de profils historiques ; les contrôles courants, dont projet actif et validation réelle, restent appliqués à l’usage. Pas de nouvel index/FK ni suppression de colonne/donnée dans ce fichier. L’ALTER nécessite un verrou de schéma et peut attendre des transactions ; application/restauration nécessitent une décision d’exploitation et une sauvegarde. Aucune application ici.

### 10.3 Limites de l’audit

Les traces relient intention, acteur serveur, catalogue, plan, validation, source, publication et exécution. Elles ne sont pas un registre WORM face à un superutilisateur DB et un backend conjointement compromis. Les timestamps supposent une horloge fiable ; un acteur simulé ne fournit pas une attribution humaine forte. Rétention, sauvegardes/restauration, rôle DB runtime distinct de migration et export externe immuable restent nécessaires.

**Tests :** variantes PostgreSQL des services/dépôts, `FlywayV7PostgresIntegrationTest`, `FlywayV8UpgradePostgresIntegrationTest`. Des tests de migration tels que `ProjectRobotCatalogMigrationTest` inspectent du texte SQL : ce n’est pas une preuve d’application sur PostgreSQL. **Vérification proposée :** D.

## 11. Entrées non fiables, IA, SSRF et Angular

### 11.1 Plan structuré et IA

`AI/robot/service/RobotPlanParser`, `RobotPlanValidator`, `RobotFileGenerator` séparent parsing, contrôle du catalogue et génération. Mots-clés, arguments et routes passent par les règles serveur. Le client déterministe ne choisit pas un fichier publié arbitraire. Les bornes DTO contribuent à limiter les entrées, sans constituer une protection DDoS globale.

`AI/robot/specification/TestSpecificationAnalysisService`, `BusinessUnderstandingValidator`, `BusinessKnowledgeRetrievalService` et `AI/robot/service/RobotScenarioGenerationService` sont distincts du chemin déterministe. Le validateur détecte certaines instructions de contournement, capacités inventées ou besoins contradictoires ; ce sont des heuristiques, pas une preuve universelle contre les prompt injections. Une sortie Ollama est une entrée non fiable, soumise au mapping et au validateur de plan.

La récupération métier est bornée et fondée sur le catalogue ; `BUSINESS_RAG_ENABLED` est faux par défaut. Sa présence ne démontre pas une plateforme documentaire multi-tenant sécurisée.

`AI/ollama/RestTemplateOllamaClient.captureForReplay` peut écrire le corps exact envoyé à Ollama lorsque `OLLAMA_DIAGNOSTIC_CAPTURE_FILE` est défini. Désactivé par défaut, il tente les permissions propriétaire 0600 et logue taille/hash ; le fichier contient néanmoins les données métier. ACL, chiffrement, rétention et accès restent à traiter. Un hash dans les logs n’anonymise pas le fichier.

### 11.2 URLs et SSRF

`AI/project/service/EnvironmentUrlValidator` limite les URLs techniques à HTTP(S), contrôle userinfo/query/fragment et applique une allowlist d’hôtes (`edupilot.allowed-runner-hosts`, `EDUPILOT_ALLOWED_RUNNER_HOSTS`, défaut `web`). Hors allowlist, adresses privées/loopback/link-local/multicast sont filtrées après résolution.

Les hôtes explicitement autorisés admettent intentionnellement des cibles internes. Une résolution DNS à la validation ne remplace pas un pare-feu contre le DNS rebinding. La validation de l’URL navigateur est différente ; le Runner contrôle sa base URL syntaxiquement sans reproduire toute la politique AI. Ressources/Browsers approuvés nécessitent aussi une politique d’egress.

### 11.3 Sécurité du navigateur et du proxy

`WEB/core/services/test-project.service.ts` conserve le token admin dans `sessionStorage`, clé `edupilot-admin-token` : accessible aux scripts de même origine, pas une authentification de session. `robot-workflow-http.ts` construit les URLs encodées et l’en-tête optionnel ; il n’ajoute pas une identité métier client.

Les validateurs de contrats TypeScript contrôlent forme/cohérence, pas le HMAC. Formulaire déterministe et catalogue distinguent conception et technique et restituent `catalogEligibilityStatus`, dont l’expiration. Masquer un bouton ne remplace pas une permission serveur.

`EduPilot-test-web/nginx.conf` relaie `/api/test-projects`, `/api/robot-scenarios`, `/api/robot-executions` vers AI. Il ne démontre pas TLS, CSP dédiée ou identité globale. Ne pas présumer CSRF/CORS/rate limiting sur la seule présence de Spring Boot/Angular : inspecter séparément ingress et déploiement.

**Tests :** `RobotPlanParserTest`, `RobotPlanValidatorTest`, `RobotFileGeneratorTest`, `BusinessUnderstandingValidatorTest`, `EnvironmentUrlValidatorTest`, `RestTemplateOllamaClientTest`, tests Angular. **Vérification proposée :** F, sans vrais appels IA dans les sélections.

## 12. Secrets et isolation Docker

### 12.1 Domaines de confiance

| Élément | Consommateur | Vigilance |
|---|---|---|
| Identifiants PostgreSQL | AI / base | Authentification DB, pas preuve cryptographique |
| `EDUPILOT_ADMIN_TOKEN` | AI / opérateur | Mutation administrative, pas permission métier |
| `ROBOT_RUNNER_TOKEN` | AI / Runner | Transport et deux usages HMAC ; rotation avec historique à traiter |
| HMAC actif et anciens de conception | AI seul | Préserver la vérification des preuves persistées |
| Clé privée Ed25519 | Runner signataire | Jamais dans AI ou navigateur |
| Clé publique / key ID V4 | AI | Non secrets, mais modification de la racine de confiance |

Les variables de conteneur sont accessibles à un administrateur du démon. Un montage RO empêche l’écriture depuis le conteneur, pas la lecture/exfiltration par le processus. `.gitignore` limite les accidents sans retirer un secret déjà suivi ni détecter toutes ses copies.

### 12.2 HMAC persistant P3.7

Source : [docker-compose.p37.e2e.yml](../docker-compose.p37.e2e.yml), service AI ; [procédure existante](./p37-design-hmac-configuration.md).

- `P37_DESIGN_HMAC_DIRECTORY` requis, emplacement externe documenté sous `%LOCALAPPDATA%\EduPilot\secrets\p37-design-hmac`.
- Bind `/run/secrets/p37-design`, RO, `create_host_path:false`.
- `SPRING_CONFIG_IMPORT=configtree:/run/secrets/p37-design/`, obligatoire.
- ID stable `p37-design-hmac-v1`.
- Fichier de propriété `edupilot.robot.deterministic-preview.integrity-key` ; anciennes clés possibles via fichier de propriété correspondant.
- Provisionnement unique hors Git, aucune clé nouvelle au démarrage, aucune réutilisation Ed25519.

Ce bind n’offre pas le chiffrement d’un gestionnaire de secrets. Vérifier ACL/sauvegardes/accès Docker Desktop sans lire le contenu. Un répertoire importé sans fichier de propriété peut laisser la valeur vide, d’où `requireKey`. Un répertoire obligatoire absent peut empêcher le démarrage avant toute Preview. Aucune commande de génération de clé n’est exécutée ou nécessaire à ce guide.

### 12.3 P3.7, sentinel et socket

Overlay de `docker-compose.integration.yml`, projet prévu `edupilot-p37`, volumes et réseau nommés P3.7. Ports liés à localhost : PostgreSQL 15433, AI 18083, test-web 14301, Runner bootstrap 18091. Le Runner est dans le profil `catalog-bootstrap` ; AI pointe par défaut vers le sentinel 8090, Ollama vers 11434. Un override Runner est possible : le comportement réel doit être confirmé sans afficher l’environnement complet.

Le sentinel répond 503. Son commentaire annonce « method/path only », mais Nginx emploie `combined`, incluant URI, referrer et user-agent. Pas de journalisation explicite du corps/token ; ne pas mettre de secrets dans une URL. L’absence d’appels au sentinel ne prouve pas l’absence de tout autre egress.

Les Compose racine/intégration et le bootstrap P3.7 montent `/var/run/docker.sock` sur le Runner. Ce pouvoir sur le démon dépasse les restrictions de ses enfants. Le profil Compose ne prouve pas un démon Sandbox séparé : une VM/démon isolé doit être établi par des preuves d’exploitation distinctes.

Les noms P3.7 évitent des collisions, pas les mouvements réseau. Un réseau nommé n’est ni une NetworkPolicy ni une interdiction d’egress ; `internal:true` n’est pas une garantie démontrée ici. Les volumes contiennent données et preuves : ne pas les supprimer.

**Preuves :** sources Compose et constructeurs de commandes. **Vérification proposée :** A ; aucun démarrage/rebuild et aucune inspection intégrale des secrets.

## 13. Production et OpenShift

[ai-k8s.yaml](../ai-k8s.yaml), [backend-k8s.yaml](../backend-k8s.yaml), [web-k8s.yaml](../web-k8s.yaml), [postgres-k8s.yaml](../postgres-k8s.yaml) montrent des déploiements historiques, références Secret/ConfigMap et persistance PostgreSQL. Image AI historique et readiness TCP ne prouvent ni la présence de ce commit ni la disponibilité des clés. Les fichiers susceptibles de contenir des secrets n’ont pas été ouverts.

Aucun déploiement Runner/test-web complet et durci pour OpenShift n’est démontré. `secretKeyRef` n’atteste pas chiffrement au repos ou rotation.

| Priorité | Mesure nécessaire | Motif |
|---|---|---|
| Avant exposition | OIDC réel, contrôle issuer/audience/dates, autorisation de tous les GET/mutations/legacy | Remplacer le mock et fermer les angles morts |
| Avant exposition | Désactiver mock/préparation locale, inventorier/isoler legacy | Réduire surface et confusion de contrats |
| Avant exposition | TLS externe/interservices, identités de service, éventuellement mTLS | Protéger tokens et métadonnées |
| Avant exécution non fiable | Runner compatible SCC sans socket hôte : Jobs dédiés ou exécuteur réellement isolé | Ne pas accorder une SCC privilégiée pour reproduire Docker |
| Avant exécution non fiable | UID arbitraire OpenShift, non-root, rootfs RO, cap drop, seccomp, quotas | UID fixe 1000 et hypothèses Docker non portables tels quels |
| Avant exposition | NetworkPolicies deny-by-default, DNS/ingress/egress explicites | Réduire SSRF/exfiltration/mouvement latéral |
| Avant exposition | Origine séparée/CSP/sandbox/téléchargement pour rapports | HTML authentique potentiellement actif |
| Exploitation | Gestionnaire de secrets, chiffrement etcd/PVC, rotation par domaine et anciennes clés | Confidentialité et conservation des preuves |
| Exploitation | Compte DB runtime minimal, rôle migration distinct, sauvegardes/restauration/audit externe | Triggers non résistants au superutilisateur |
| Exploitation | Images digest/signatures/SBOM/scans et registre contrôlé | Digest = identité, pas innocuité |
| Avant réplication | PVC compatible secure streams/atomic move/fsync/locks et anti-rejeu partagé | Pas de repli permissif ni état distribué incohérent |
| Exploitation | Temps synchronisé, alertes expiration/clé inconnue/UNKNOWN, rétention | Les contrôles reposent sur temps et preuves disponibles |
| Qualification | Tests croisés d’accès, SSRF, HTML actif, charge et vrais workloads | Les mocks n’observent pas ingress, réseau et SCC |

Ces besoins ne justifient ni suppression de signature ni allongement de TTL pour rendre un environnement compatible.

### État d’implémentation à retenir

| Mécanisme | État au commit analysé |
|---|---|
| Token administratif et token Runner | Implémentés ; secrets réels et canaux réseau non vérifiés |
| Identité et permissions P3.7 | Simulées, explicitement bornées aux profils locaux |
| Identité utilisateur OIDC / RBAC d’entreprise | Non démontrée dans le parcours AI ; ports et propositions documentaires seulement |
| Admission logique, HMAC schéma 2, rotation des anciennes clés de conception | Implémentés ; montage et persistance réels à qualifier |
| V4 Ed25519, contrôles physiques et admission déterministe | Implémentés ; signataire, fichiers, image et horloge déployés non vérifiés |
| Publication durable et anti-rejeu Runner | Implémentés ; garanties multi-réplicas et stockage cible à qualifier |
| Intégrité des rapports versionnés | Implémentée ; protection contre contenu HTML actif partielle à l’échelle du produit |
| Isolation des enfants Docker | Restrictions construites et testées ; privilège du socket Runner reste critique |
| Déploiement OpenShift durci, audit externe immuable, rotation des sceaux Runner | Recommandations / intégrations restant à établir |

## 14. Cartographie des tests et valeur probante

### 14.1 Backend AI

Chemins relatifs à AIT. Tests inspectés, **non exécutés** pendant cette mission.

| Classe(s) | Démonstration réelle | Limite |
|---|---|---|
| `project/security/AdminMutationFilterTest` | Token, profils, méthode/route exacte, refus et voisins sensibles | Pas toutes les routes hors préfixe |
| `robot/preview/LocalDraftSecurityTest`, `project/security/ProjectAccessGuardTest` | Fail-closed et permissions/projets du mock | Pas RBAC d’entreprise |
| `robot/preview/LogicalDesignWorkflowTest` | MockMvc avec filtre/contrôleurs, vraie logique HMAC/mapping, persistance simulée | Pas intégration Docker/PostgreSQL réelle |
| `robot/catalog/project/DesignCatalogServiceTest` | Logique/version/design_enabled sans certification | Pas les fichiers déployés |
| `robot/catalog/certification/CertificationVerifierTest`, `CertifiedCatalogEligibilityServiceTest` | Signature, contexte, dates et preuves | Pas l’intégrité de l’hôte signataire |
| `RobotCatalogCertificationServiceTest`, `RobotCatalogPhysicalProofServiceTest`, `RunnerCertificationClientTest` dans le même package | Orchestration et recontrôles/contrat client | Pas un vrai lancement Docker |
| `robot/preview/DeterministicPreviewProofVerifierTest` | MAC, altérations, expiration, clés et compatibilité | Pas montage persistant du secret |
| `robot/preview/DeterministicPreviewSemanticValidatorTest`, `DeterministicPreviewServiceTest` | Reconstruction et logique | Pas adéquation fonctionnelle du site testé |
| `robot/preview/ScenarioProvenanceServiceTest`, `ScenarioPreparationAuditServiceTest` | Portée, intégrité et lecture d’archive | Pas audit externe inviolable |
| `robot/preview/ScenarioPreparationServiceTest`, `ScenarioPublicationServiceTest` | Approbation, hashes, V4 et reprises | Pas tous les modes de panne du stockage cible |
| `robot/scenario/execution/ScenarioExecutionAdmissionServiceTest`, `VersionedRobotExecutionServiceTest` | Admission/idempotence/ambiguïté/replay | Pas isolation noyau ou réseau réel |
| `robot/service/RobotSuitePublisherTest`, `RobotSuiteStorageArchitectureTest` | Stockage et contrat architectural | Pas tous les PVC |
| `robot/service/RobotPlanParserTest`, `RobotPlanValidatorTest`, `RobotFileGeneratorTest` | Entrées et génération structurée | Pas preuve universelle de sûreté Robot |
| `project/service/EnvironmentUrlValidatorTest` | Syntaxe et adresses | Pas pare-feu ni DNS rebinding réel |

Méthodes formatrices de `LogicalDesignWorkflowTest` : `simulatedBusinessApprovalNeedsNoAdminTokenOrV4`, `simulatedBusinessApprovalRejectsMissingPermissionsAndUnauthorizedProject`, `simulatedBusinessApprovalStillRejectsTamperingAndStaleContent`, `technicalPreparationAndPublicationAndExecutionRetainStrictAdmission`, `theSameLogicalProofCanBeApprovedPreparedPublishedAndAdmittedAfterExplicitCertification`, `changedLogicalRevisionBlocksApprovalButNotArchiveReading`.

Les variantes `robot/preview/*PostgresIntegrationTest`, dépôts catalogue et `robot/scenario/persistence/*PostgresIntegrationTest` vérifient transactions/contraintes sur PostgreSQL via leur infrastructure dédiée. `RunnerAiCryptographicInteropTest` relève du profil `interop-tests` et est exclu du parcours de compilation par défaut : le succès d’une suite ordinaire ne prouve pas ce test d’interop.

### 14.2 Runner, Python et Angular

| Test / chemin | Ce qu’il apporte |
|---|---|
| `RUNT/service/VerifiedRequestAuthorizerTest` | MAC de fixtures, anti-rejeu concurrent et marqueurs persistants |
| `RUNT/service/VerifiedBundleSnapshotterTest` | Chemins/liens/mutations/limites et fournisseurs de fichiers |
| `RUNT/service/VerifiedRobotExecutionServiceTest` | Octets capturés avant attente ; Docker simulé |
| `RUNT/service/DockerExecutionImageVerifierTest` | Décision sur réponses Docker simulées |
| `RUNT/service/ReportIntegrityServiceTest` | MAC et altérations de fichiers temporaires, récupération |
| `RUNT/service/ResourceCertificationServiceTest` | Signature sur fixtures et erreurs |
| `RUNT/docker/DockerRobotExecutorTest`, `DockerResourceVerifierTest` | Restrictions des commandes, pas audit du démon |
| `RUNT/docker/DockerVerifiedExecutionIntegrationTest` | Test Docker opt-in, non lancé ici |
| `EduPilot-web/e2e/tools/test_verify_robot_resources.py` | Politique du parseur, pas preuve des corps Robot |
| `WEB/core/services/robot-workflow-contract.spec-runner.ts` | Contrats HTTP et cohérence |
| `WEB/features/scenario-workbench/deterministic-scenario-form.spec-runner.ts` | Saisie/admission/erreurs |
| `WEB/features/scenario-library/business-review.spec-runner.ts` | Revue/validation et hash attendu |
| `WEB/features/scenario-library/scenario-publication.spec-runner.ts` | États de publication |
| `WEB/features/versioned-executions/versioned-execution.spec-runner.ts` | Historique et téléchargement vérifié |
| `EduPilot-test-web/e2e/resources/p37.robot` et suites associées | Banc présent ; fichiers ≠ résultat d’exécution attesté |

Les tests Angular utilisent compilation ciblée et Node/JSDOM ; ils ne remplacent pas navigateur réel, WebCrypto, CSP, proxy et réseau. Aucun total de PASS applicatifs n’est annoncé ici.

## 15. Ateliers PowerShell 5.1

### Précautions et prérequis

**Recettes proposées uniquement.** A/B/D/E lisent un environnement existant ; C écrit des données métier et demande une autorisation sur un projet de qualification dédié. F écrit des artefacts de build et peut générer des clés de fixtures temporaires : non exécuté dans cette mission sans création de secret.

Prérequis : PowerShell Windows 5.1, outils déjà installés, contexte/dépôt autorisés. Éviter transcript, verbose HTTP, dump de corps/en-têtes, inspection Docker intégrale, rendu Compose complet et lecture `.env`/Secret Kubernetes. Aucun secret en argument de processus, URL ou rapport. `curl` peut être un alias de cmdlet : utiliser les noms explicites ci-dessous.

### A. Identifier l’environnement sans le recréer

```powershell
Set-Location 'D:\dev\IA\EduPilot-project'
git branch --show-current
git rev-parse HEAD
git status --short

docker context show
docker context ls --format '{{.Name}} {{.DockerEndpoint}}'
docker ps --filter 'label=com.docker.compose.project=edupilot-p37' `
  --format '{{.Names}} | {{.Image}} | {{.Status}}'
```

Attendu : branche/commit du titre et conteneurs du projet existant dans le démon accessible. Liste vide → diagnostic de contexte, pas autorisation de recréer P3.7. Ne pas changer de contexte ou lancer Compose pour réparer cette absence.

Après identification d’un Runner existant, propriétés sélectionnées sans environnement :

```powershell
$RunnerContainer = 'edupilot-p37-robot-runner-1' # Adapter au nom observé
# Pas de docker inspect intégral : il peut révéler les secrets.
docker inspect --format '{{range .Mounts}}{{println .Destination .RW}}{{end}}' $RunnerContainer
docker inspect --format '{{json .HostConfig.ReadonlyRootfs}}' $RunnerContainer
docker inspect --format '{{json .HostConfig.CapDrop}}' $RunnerContainer
docker inspect --format '{{json .HostConfig.SecurityOpt}}' $RunnerContainer
```

Attendu : destinations/modes de montage ; signaler le socket s’il existe. Ces observations concernent le Runner, pas automatiquement ses conteneurs enfants.

Contrôle de forme Compose, si environnement et répertoire HMAC ont déjà été provisionnés :

```powershell
# Version Compose compatible !override / !reset requise.
# Conserver --quiet pour ne pas exposer les valeurs interpolées.
docker compose -p edupilot-p37 --env-file integration/.env.integration `
  -f docker-compose.integration.yml -f docker-compose.p37.e2e.yml config --quiet
if ($LASTEXITCODE -ne 0) { throw 'Compose invalide ou prérequis manquants' }
```

Ne démarre rien ; lit l’interpolation sans l’afficher. Zéro prouve une configuration analysable, pas le montage réel du secret ni ses ACL. Ne pas ouvrir la clé pour vérifier le fichier.

### B. Comparer admission logique et technique par GET

Helper compatible 5.1 : sortie restreinte à statut et diagnostics, sans corps complet ni en-têtes.

```powershell
function Get-EduPilotDiagnostic {
    param([Parameter(Mandatory=$true)][string]$Uri)
    $status = $null
    $body = $null
    try {
        $response = Invoke-WebRequest -UseBasicParsing -Method Get -Uri $Uri -ErrorAction Stop
        $status = [int]$response.StatusCode
        $body = $response.Content
    } catch [System.Net.WebException] {
        $response = $_.Exception.Response
        if ($null -eq $response) { throw 'API inaccessible : vérifier URL et réseau' }
        try {
            $status = [int]$response.StatusCode
            $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
            try { $body = $reader.ReadToEnd() } finally { $reader.Dispose() }
        } finally { $response.Close() }
    }
    $payload = $null
    try { $payload = $body | ConvertFrom-Json } catch { }
    [pscustomobject]@{
        HttpStatus = $status
        Code = $payload.code
        Status = $payload.status
        CatalogEligibilityStatus = $payload.catalogEligibilityStatus
        ConfigurationVersion = $payload.configurationVersion
        Eligible = $payload.eligible
    }
}

$Api = 'http://127.0.0.1:18083'
$ProjectId = '00000000-0000-0000-0000-000000000001'
$ProjectUri = "$Api/api/test-projects/$ProjectId"
Get-EduPilotDiagnostic "$ProjectUri/robot-catalog/design-eligibility"
Get-EduPilotDiagnostic "$ProjectUri/robot-catalog/eligibility"
```

Les réponses `CatalogEligibilityResponse` des deux GET utilisent **`status`**. Les erreurs d’indisponibilité sur d’autres contrats exposent notamment **`catalogEligibilityStatus`** ; ne pas confondre ces enveloppes.

Attendu pour logique courante/V4 expirée : 200 `DESIGN_READY` d’un côté, refus technique d’expiration de l’autre, typiquement `CATALOG_CERTIFICATION_EXPIRED`. Une activation absente, preuve manquante ou configuration de confiance invalide peut produire un autre refus avant celui d’expiration : conserver le code réel.

```powershell
$capabilities = Invoke-RestMethod -Method Get -Uri "$ProjectUri/deterministic-capabilities"
$capabilities | Select-Object projectId, catalogConfigurationVersion, registryVersion
$capabilities.capabilities | Select-Object id, label
```

Attendu : capacités compatibles. 403 si projet/permissions insuffisants ; 503 si identité indisponible ; 409 si logique refusée. Ces GET ne recertifient pas.

### C. Preview → DRAFT → validation sur un projet autorisé

**Atelier avec écritures, non réalisé par cette mission.** Nécessite accord de l’exploitant, projet dédié, catalogue logique courant, mock explicitement admis, trois permissions de conception et secret persistant déjà provisionné. Pas sur des données historiques.

Préparer `preview-request.json` non secret selon `DeterministicPreviewRequest` et les capacités annoncées : `name`, `businessDescription`, `steps` (`capability`, `parameters`). Ne pas inventer de capacité/route ; aucun acteur/rôle/source/HMAC dans ce fichier.

```powershell
$request = Get-Content -LiteralPath '.\preview-request.json' -Raw
$preview = Invoke-RestMethod -Method Post -Uri "$ProjectUri/deterministic-previews" `
  -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($request))
$preview | Select-Object previewId, generationMode, expiresAt
$preview.validation | Select-Object status
$preview.assembly | Select-Object status

$draftRequest = @{
    previewId = [string]$preview.previewId
    businessName = 'Qualification de conception logique'
    businessDescription = 'Scénario créé explicitement sur le projet de qualification.'
} | ConvertTo-Json
$draft = Invoke-RestMethod -Method Post -Uri "$ProjectUri/scenarios/from-deterministic-preview" `
  -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($draftRequest))
$draft | Select-Object scenarioId, versionId
```

Utiliser les UUID du reçu, sans afficher la totalité du plan :

```powershell
$ScenarioId = [string]$draft.scenarioId
$VersionId = [string]$draft.versionId
$VersionUri = "$ProjectUri/scenarios/$ScenarioId/versions/$VersionId"
$review = Invoke-RestMethod -Method Get -Uri "$VersionUri/business-validation/content"
$validationRequest = @{
    expectedContentHash = [string]$review.contentHash
    idempotencyKey = [guid]::NewGuid().ToString()
} | ConvertTo-Json
$approval = Invoke-RestMethod -Method Post -Uri "$VersionUri/business-validation" `
  -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($validationRequest))
$approval | Select-Object id, versionId, contentHash
$provenance = Invoke-RestMethod -Method Get -Uri "$VersionUri/provenance"
$provenance | Select-Object projectId, scenarioId, versionId, kind, generationMode
Get-EduPilotDiagnostic "$VersionUri/preparation-audits"
```

Aucun token admin envoyé. Attendu : Preview valide/assemblée, DRAFT et approbation réussis, provenance déterministe lisible. L’UUID d’idempotence n’est pas une clé cryptographique. Le reçu provenance ne démontre pas directement le numéro de schéma : D pour l’observer.

Après un redémarrage **autorisé et effectué séparément**, relire une provenance déjà consommée puis créer une nouvelle Preview : ancienne preuve vérifiable, ID de clé stable attendu. Pas de commande de redémarrage ici. Une Preview non consommée peut avoir expiré sans perte de clé.

Pour démontrer zéro appel Runner/Ollama, corréler la fenêtre du banc sentinel, les interactions des tests et, si nécessaire, une capture réseau contrôlée. Un compteur sentinel inchangé ne suffit pas à exclure une URL d’override. Ne pas publier de logs bruts contenant URI/referrers/données métier.

### D. SQL lecture seule : identité de base, migrations et schémas de preuve

Prérequis : cible et accès autorisés préexistants. Confirmer le nom du conteneur avec A ; ne pas exposer de mot de passe ou modifier `pg_hba.conf` pour rendre ce test fonctionnel.

```powershell
$PgContainer = 'edupilot-p37-postgres-1'
$Sql = @'
BEGIN READ ONLY;
SET LOCAL statement_timeout = '5s';
SELECT current_database(), current_user, current_schema();
SELECT installed_rank, version, description, checksum, success
  FROM edupilot_test.flyway_schema_history ORDER BY installed_rank;
SELECT column_name, data_type, is_nullable, column_default
  FROM information_schema.columns
 WHERE table_schema = 'edupilot_test'
   AND table_name = 'test_project_robot_profile'
   AND column_name = 'design_enabled';
SELECT evidence->>'schemaVersion' AS schema_version,
       evidence->>'integrityKeyId' AS key_id,
       evidence->>'generationMode' AS generation_mode, count(*)
  FROM edupilot_test.test_robot_scenario_provenance
 GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;
SELECT conrelid::regclass AS relation, conname, contype
  FROM pg_constraint WHERE connamespace = 'edupilot_test'::regnamespace
 ORDER BY 1, 2;
SELECT tablename, indexname FROM pg_indexes
 WHERE schemaname = 'edupilot_test' ORDER BY 1, 2;
SELECT event_object_table, trigger_name, event_manipulation
  FROM information_schema.triggers
 WHERE trigger_schema = 'edupilot_test' ORDER BY 1, 2;
COMMIT;
'@
# Adapter seulement les noms non secrets à la base préalablement identifiée.
$Sql | docker exec -i $PgContainer psql -X -U edupilot_it -d edupilot_it -v ON_ERROR_STOP=1
if ($LASTEXITCODE -ne 0) { throw 'Contrôle incomplet ; aucune correction automatique' }
```

Attendu : bonne identité DB, migrations réellement appliquées, schéma 2/key ID stable des nouvelles provenances et archives non converties. Un key ID est public, pas la clé. Ne pas sélectionner tout `evidence` ou des données de connexion.

L’absence de colonne avant V13 est attendue. Un schéma ancien peut refuser la requête de provenance : prérequis non satisfait, pas autorisation de migrer. Cette lecture constate structure et métadonnées ; le service provenance vérifie le HMAC sans exposer son secret.

### E. Rapport téléchargé : vérifier sans ouvrir le HTML

Prérequis : exécution versionnée existante et autorisée, métadonnées AI, fichier téléchargé via le parcours versionné, répertoire local d’accès restreint.

```powershell
$ExecutionId = '<UUID exécution existante>'
$ExecutionUri = "$ProjectUri/robot-executions/$ExecutionId"
$reports = Invoke-RestMethod -Method Get -Uri "$ExecutionUri/reports"
$reports | Select-Object type, sha256, byteSize

$ReportPath = 'D:\qualification\rapport-telecharge.html'
$ExpectedSha256 = '<sha256 des métadonnées autorisées>'
$ExpectedByteSize = 0L # Remplacer par la valeur exacte de byteSize
$actual = (Get-FileHash -LiteralPath $ReportPath -Algorithm SHA256).Hash.ToLowerInvariant()
$size = (Get-Item -LiteralPath $ReportPath).Length
[pscustomobject]@{
    Sha256Matches = ($actual -ceq $ExpectedSha256)
    SizeMatches = ($size -eq $ExpectedByteSize)
}
```

Attendu : deux TRUE. Ce contrôle n’authentifie pas le sceau HMAC et ne prouve pas l’innocuité du HTML. Ne pas altérer un rapport réel pour tester la détection : employer les fichiers temporaires de `ReportIntegrityServiceTest`.

### F. Tests ciblés ultérieurs sans Runner/Ollama

Recette non exécutée. Prérequis : JDK/Maven compatibles avec les POM, dépendances disponibles ; Node/npm et Python/Robot pour les autres suites. Ces tests produisent des builds/fixtures. Ne pas lancer un `mvn test` global non examiné : certains tests utilisent Testcontainers.

```powershell
Set-Location 'D:\dev\IA\EduPilot-project'
$AiTests = 'AdminMutationFilterTest,LocalDraftSecurityTest,ProjectAccessGuardTest,DesignCatalogServiceTest,LogicalDesignWorkflowTest,DeterministicPreviewProofVerifierTest,DeterministicPreviewSemanticValidatorTest,ScenarioProvenanceServiceTest,ScenarioPreparationServiceTest,ScenarioPublicationServiceTest,ScenarioExecutionAdmissionServiceTest,VersionedRobotExecutionServiceTest,CertificationVerifierTest,CertifiedCatalogEligibilityServiceTest'
mvn -f EduPilot-ai/pom.xml "-Dtest=$AiTests" test
if ($LASTEXITCODE -ne 0) { throw 'Tests AI en échec' }

$RunnerTests = 'VerifiedRequestAuthorizerTest,VerifiedBundleSnapshotterTest,VerifiedRobotExecutionServiceTest,DockerExecutionImageVerifierTest,ReportIntegrityServiceTest,ResourceCertificationServiceTest,DockerRobotExecutorTest,DockerResourceVerifierTest'
mvn -f EduPilot-robot-runner/pom.xml "-Dtest=$RunnerTests" test
if ($LASTEXITCODE -ne 0) { throw 'Tests Runner en échec' }

Push-Location EduPilot-test-web
try {
    npm run test:unit
    if ($LASTEXITCODE -ne 0) { throw 'Tests Angular en échec' }
} finally { Pop-Location }

Push-Location EduPilot-web/e2e/tools
try {
    python -m unittest test_verify_robot_resources
    if ($LASTEXITCODE -ne 0) { throw 'Tests parseur en échec' }
} finally { Pop-Location }
```

Attendu : suites sélectionnées sans échec ; conserver rapports, tests ignorés et versions d’outils. Pas de PostgreSQL Testcontainers, d’interop opt-in, d’intégration Docker réelle ou d’E2E navigateur dans cette sélection.

Cas négatifs à vérifier sur fixtures, sans toucher la production :

| Fixture / condition | Refus attendu |
|---|---|
| Retirer VALIDATE_SCENARIO ou PROJECT_ACCESS, changer projet admis | 403 métier |
| Mock désactivé sans token, admin configuré | 401 du filtre pour le POST protégé |
| Mock activé dans un profil interdit | Échec de démarrage ; aucune exemption permise |
| Méthode, suffixe ou route voisine | Pas d’exemption locale |
| Preuve/MAC/acteur/projet/plan modifié | Refus d’authenticité ou de cohérence |
| Catalogue invalide, design désactivé ou validation obsolète | Diagnostic logique précis |
| V4 absente/expirée et schéma 2 valide | Conception/validation métier possibles ; nouvelle opération technique déterministe refusée |
| Ancienne preuve schéma 1 | Contrôles historiques conservés |
| Autorisation Runner rejouée | Un seul consommateur |
| Ressource/rapport altéré, symlink, image différente | Refus avant usage selon le chemin |

### G. Précontrôles OpenShift en lecture seule

Contexte existant autorisé, aucune commande `apply`, `rollout` ou changement de SCC :

```powershell
oc whoami --show-server
oc project -q
oc auth can-i get pods -n edupilot
oc auth can-i create pods -n edupilot
oc get networkpolicy -n edupilot -o name
oc get deployment ai -n edupilot -o 'jsonpath={.spec.template.spec.securityContext}'
oc get deployment ai -n edupilot -o 'jsonpath={.spec.template.spec.containers[*].securityContext}'
oc get deployment ai -n edupilot -o 'jsonpath={.spec.template.spec.containers[*].image}'
```

Attendu : contexte, droits et politiques réels. Un `securityContext` vide dans le Deployment n’exclut pas les protections ajoutées par admission/SCC ; inspecter ensuite les pods effectifs par un opérateur. Ne pas employer `oc get secret -o yaml` ou afficher l’environnement pour documenter la sécurité.

## 16. Diagnostic : identifier la bonne couche

| Symptôme | Couche à examiner | Action sûre |
|---|---|---|
| `ADMIN_TOKEN_INVALID` | Filtre, URI/méthode, profil/guard | Vérifier contrat exact, pas supprimer la protection globale |
| `ADMIN_API_DISABLED` | Configuration admin absente | Vérifier noms de propriétés sans afficher le secret |
| `DRAFT_SECURITY_UNAVAILABLE` | Fournisseur local désactivé | Confirmer environnement, pas activer un mock en production |
| `PROJECT_PERMISSION_DENIED` | Acteur/projet/permissions serveur | Contrôler habilitation ; token admin ne l’ajoute pas |
| `CATALOG_VALIDATION_OBSOLETE` | Version validée vs courante | Validation logique explicite après revue |
| `DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE` | HMAC conception / ID / montage | Vérifier configuration sans ouvrir la clé |
| `DETERMINISTIC_PREVIEW_KEY_UNKNOWN` | Ancienne clé indisponible | Restaurer trousseau autorisé, pas resigner les preuves |
| `CATALOG_CERTIFICATION_EXPIRED` | Dates V4 / technique | Conserver conception indépendante, certification explicite pour technique |
| `RUNNER_UNAVAILABLE` | URL/réseau/sentinel/service | Décrire indisponibilité sans présumer son intention |
| `UNKNOWN` | Demande de lancement ambiguë | Investiguer et appliquer replay, pas retry automatique |
| `REPORT_DIGEST_UNAVAILABLE` | WebCrypto/contexte navigateur | Corriger prérequis, pas retirer vérification |
| Rapport refusé après rotation Runner | Secret historique du sceau | Examiner politique de rotation, pas accepter sans preuve |

Reconnecter systématiquement le Runner ne résout pas une erreur logique ; affaiblir V4 pour débloquer la conception serait une correction de la mauvaise frontière.

## 17. Documentation existante

| Document | Apport / précaution |
|---|---|
| [p37-logical-design.md](./p37-logical-design.md) | Séparation et compatibilité |
| [p37-design-hmac-configuration.md](./p37-design-hmac-configuration.md) | Provisionnement opérateur ; non exécuté ici |
| [p37-v13-migration-audit.md](./p37-v13-migration-audit.md) | Audit, pas preuve d’application |
| [phase-6.3.5-A-preview-draft-local-security.md](./phase-6.3.5-A-preview-draft-local-security.md) | Contrats antérieurs à relire avec schéma 2 |
| [phase-6.3.6-A-validation-metier-preparation-source.md](./phase-6.3.6-A-validation-metier-preparation-source.md) | Approbation/préparation séparées |
| [phase-6.3.6-B-abstraction-stockage.md](./phase-6.3.6-B-abstraction-stockage.md) | Port de stockage |
| [phase-6.3.6-B-publication-durable.md](./phase-6.3.6-B-publication-durable.md) | Réservations et reprise |
| [phase-6.3.6-C-execution-verifiee.md](./phase-6.3.6-C-execution-verifiee.md) | Admission et bundle |
| [phase-5.7-rbac-functional-certification.md](./phase-5.7-rbac-functional-certification.md) | Proposition de rôles ; pas un RBAC utilisateurs implémenté |
| [local-compose-security.md](./local-compose-security.md) | Hygiène locale, pas certification production |
| [p37.1-e2e-bench.md](./p37.1-e2e-bench.md) | Banc et résultats à associer à leur contexte |

En cas de divergence : suivre le code du commit, son contrat testé, puis qualifier le déploiement autorisé. Une intention dans `docs/` n’est pas une fonctionnalité opérationnelle.

## 18. Glossaire

| Terme | Sens |
|---|---|
| Authentification | Établir une identité ou possession d’un secret |
| Autorisation | Décider d’une action permise sur un projet |
| Fail-closed | Refuser sans prérequis au lieu de supposer la confiance |
| Hash | Résumé déterministe ; SHA-256 sans clé |
| HMAC | Authentification symétrique ; détenteur du secret capable de produire/vérifier |
| Ed25519 | Signature asymétrique vérifiable avec clé publique |
| Canonicalisation | Représentation stable avant hash/signature |
| Attestation V4 | Observation physique signée, liée au contexte et à une durée |
| Snapshot logique | Catalogue canonique sans prétention de disponibilité physique |
| Provenance | Liaison vérifiable intention/Preview/plan/version |
| Admission | Prérequis courants d’une action, distincts d’une lecture d’archive |
| Nonce | Aléa liant demande et réponse |
| TTL | Durée de validité propre à un protocole |
| TOCTOU | Modification entre contrôle et usage |
| Idempotence | Même commande répétée, même effet retrouvé |
| Anti-rejeu | Consommation unique d’une autorisation |
| Digest image | Identité d’octets, plus stricte qu’un tag, pas innocuité |
| SSRF | Requête serveur détournée vers une cible non autorisée |
| CSP | Politique navigateur limitant notamment le contenu actif |
| SCC | Contraintes de sécurité des pods OpenShift |
| WORM | Stockage non réinscriptible ; les triggers PostgreSQL n’en sont pas une implémentation |

## 19. Bilan des preuves de la mission

| Vérification | Statut |
|---|---|
| Branche/HEAD | Vérifiés par Git, conformes au titre |
| Sources/tests/migrations/configurations non secrètes | Analysés en lecture seule |
| Guide et liens locaux | PASS : 23 liens existants, chemins sources explicites vérifiés, 34 délimiteurs de blocs équilibrés, contrôle des espaces Git sans erreur |
| Tests Java/Angular/Python/E2E | Non exécutés |
| Docker/API/réseau/PostgreSQL | Non interrogés |
| Migration/secret/certification/déploiement | Aucune opération |
| Code/configuration de production/commit/push | Aucune modification ni opération |

Les commandes effectivement utilisées relèvent de `git status --short`, `git rev-parse`, `rg`/`rg --files`, `cat`, `sed` et de contrôles documentaires. La seule écriture livrée est ce Markdown. Les ateliers sont des recettes, pas un journal d’exécution.

Les contrôles documentaires comprennent un script Python 3 de vérification des liens/chemins et `git diff --no-index --check /dev/null docs/EDUPILOT_SECURITY_ARCHITECTURE_GUIDE.md`. Les six blocs Mermaid ont été contrôlés comme blocs Markdown ; leur rendu graphique n’a pas été exécuté. Les onze blocs PowerShell ont été relus statiquement, sans exécution dans Windows PowerShell 5.1. Aucun fichier de production suivi n’apparaît dans `git diff --name-only` ; les archives et images non suivies déjà présentes n’ont pas été modifiées.


---

# PARTIE II — Parcours visuel et ateliers pédagogiques approfondis

> **Mode d'emploi.** Cette partie complète les chapitres 1 à 19 sans en modifier les constats. Les schémas illustrent les contrats décrits dans le guide Codex au commit `d7e624c6` ; ils ne constituent pas une mesure du déploiement. Les commandes sont des **exemples proposés, non exécutés**. Exécuter uniquement dans un environnement autorisé, une commande à la fois. Les exemples qui modifient des données sont explicitement signalés.

## 20. Vue d'ensemble : où se prennent les décisions de sécurité ?

```mermaid
flowchart TB
    subgraph Client[Zone non fiable : navigateur]
      UI[Angular test-web]
    end
    subgraph API[Zone applicative : EduPilot-ai]
      FILTRE[AdminMutationFilter\nToken ou exemption locale exacte]
      ACTEUR[CurrentActorProvider\nIdentité serveur]
      RBAC[ProjectAccessGuard\nPermissions + projet]
      LOGIQUE[Admission logique\nDESIGN_READY]
      TECH[Admission technique\nV4 valide et actuelle]
      HMAC[HMAC Preview schéma 2]
    end
    subgraph DATA[Zone persistante]
      PG[(PostgreSQL\nContraintes + audits)]
      KEY[Secret HMAC conception\nmontage RO]
    end
    subgraph EXEC[Zone exécution privilégiée]
      RUNNER[Robot Runner\nToken + anti-rejeu]
      DOCKER[Docker daemon\nfrontière critique]
      CHILD[Conteneur Robot\nrestrictions d'exécution]
    end
    UI --> FILTRE --> ACTEUR --> RBAC
    RBAC --> LOGIQUE --> HMAC --> PG
    KEY -.-> HMAC
    RBAC --> TECH --> RUNNER --> DOCKER --> CHILD
    TECH --> PG
    RUNNER --> PG
    classDef danger fill:#fef2f2,stroke:#b91c1c,color:#7f1d1d
    class DOCKER danger
```

**Lecture guidée :** le navigateur n'est jamais une source d'identité fiable. L'exemption locale du filtre administratif ne supprime pas les permissions serveur. Le chemin logique s'arrête à la conception/validation métier ; le chemin technique exige la certification physique V4. Le Runner et surtout le socket Docker représentent une frontière de confiance plus sensible.

**Exemple concret.** Un utilisateur local autorisé crée une Preview valide alors que la certification V4 a expiré. La Preview peut être admissible, mais une nouvelle préparation physique reste refusée. Ce n'est pas une contradiction : ce sont deux décisions distinctes.

## 21. Authentification, autorisation et identité : ne plus les confondre

```mermaid
flowchart LR
    REQ[POST /deterministic-previews] --> FILTER{Filtre admin}
    FILTER -->|Exemption locale exacte| IDENT[Identité simulée côté serveur]
    FILTER -->|Token correct| IDENT
    FILTER -->|Autre cas| DENY[401 ou 503]
    IDENT --> GUARD{Projet + CREATE_DRAFT ?}
    GUARD -->|Non| FORBID[403]
    GUARD -->|Oui| CAT{Catalogue logique valide ?}
    CAT -->|Non| CONFLICT[409 / diagnostic]
    CAT -->|Oui| OK[Création Preview + HMAC]
```

### Cas d'école

| Situation | Ce qui doit se passer selon le contrat décrit | Pourquoi |
|---|---|---|
| Mauvais `X-EduPilot-Admin-Token` sur une mutation non exemptée | 401 `ADMIN_TOKEN_INVALID` | La possession du secret administratif n'est pas démontrée |
| Token administratif absent et admin non configuré, route protégée | 503 `ADMIN_API_DISABLED` | Échec fermé |
| Exemption locale correcte, mais projet non autorisé | 403 `PROJECT_PERMISSION_DENIED` | L'exemption n'accorde pas `PROJECT_ACCESS` |
| Projet autorisé, sans `CREATE_DRAFT` | 403 | L'accès au projet ne suffit pas pour créer |
| Client transmet un faux en-tête d'identité sur les contrôleurs concernés | 400 `CLIENT_IDENTITY_FORBIDDEN` | L'identité doit venir du serveur |

### Commandes de lecture seule : retrouver les contrôles dans le dépôt

Depuis `D:\dev\IA\EduPilot-project` :

```powershell
# Localiser les points de décision, sans lire de fichier secret.
Get-ChildItem .\EduPilot-ai\src\main\java -Recurse -Filter '*.java' |
  Select-String -Pattern 'class AdminMutationFilter|class LocalDraftSecurity|class ProjectAccessGuard|class ProjectAuthorizationService' |
  Select-Object Path, LineNumber, Line
```

```powershell
# Examiner les noms de permissions présents dans le code (lecture seule).
Get-ChildItem .\EduPilot-ai\src\main\java -Recurse -Filter '*.java' |
  Select-String -Pattern 'PROJECT_ACCESS|CREATE_DRAFT|VALIDATE_SCENARIO|PREPARE_ROBOT_SOURCE|PUBLISH_SCENARIO|EXECUTE_SCENARIO' |
  Select-Object -First 35 Path, LineNumber, Line
```

**Question de compréhension :** pourquoi `X-EduPilot-Admin-Token` valide ne doit-il jamais suffire à autoriser la publication d'un scénario d'un autre projet ? Réponse : le token vérifie un secret administratif, tandis que l'autorisation métier vérifie l'acteur, le projet et `PUBLISH_SCENARIO`.

## 22. Cryptographie : trois protections, trois problèmes

```mermaid
flowchart TB
    A[Contenu métier / ressource] --> SHA[SHA-256\nEmpreinte sans clé]
    A --> MAC[HMAC-SHA256\nSecret partagé]
    A --> SIG[Ed25519\nClé privée du Runner]
    SHA --> X[Détecter une divergence\navec une référence fiable]
    MAC --> Y[Authentifier une preuve\nde conception]
    SIG --> Z[Authentifier une attestation\nphysique V4]
```

| Question | SHA-256 | HMAC-SHA256 | Ed25519 |
|---|---|---|---|
| Une clé secrète est-elle nécessaire ? | Non | Oui, partagée | Oui pour signer, non pour vérifier avec la clé publique |
| Peut-on recalculer la preuve après modification sans secret ? | Oui | Non | Non |
| Usage EduPilot | Empreintes de sources, ressources, rapports | Preview déterministe, demandes Runner, sceaux de rapports (domaines distincts) | Certification physique V4 |
| Limite majeure | Une référence elle-même falsifiée trompe la comparaison | Le détenteur de la clé peut forger un MAC | La signature n'assure pas qu'un programme est inoffensif |

### Atelier SHA-256 local, sans secret et sans toucher au projet

```powershell
# Démonstration uniquement en mémoire : deux chaînes distinctes, deux empreintes.
$sha = [System.Security.Cryptography.SHA256]::Create()
try {
    $a = [Text.Encoding]::UTF8.GetBytes('scenario=connexion;resultat=OK')
    $b = [Text.Encoding]::UTF8.GetBytes('scenario=connexion;resultat=KO')
    $ha = [BitConverter]::ToString($sha.ComputeHash($a)).Replace('-', '').ToLowerInvariant()
    $hb = [BitConverter]::ToString($sha.ComputeHash($b)).Replace('-', '').ToLowerInvariant()
    [pscustomobject]@{ Identiques = ($ha -ceq $hb); LongueurHex = $ha.Length }
} finally { $sha.Dispose() }
```

**Résultat attendu :** `Identiques=False`, `LongueurHex=64`. Cette démonstration n'authentifie aucun auteur.

### Atelier HMAC avec une clé fictive de démonstration

> **Attention :** la clé ci-dessous est volontairement publique et faible ; elle ne doit jamais être utilisée pour EduPilot ou pour protéger une donnée réelle.

```powershell
$demoKey = [Text.Encoding]::UTF8.GetBytes('CLE-DE-DEMONSTRATION-NON-SECRETE')
$demoMessage = [Text.Encoding]::UTF8.GetBytes('preview=123;project=demo')
$hmac = New-Object System.Security.Cryptography.HMACSHA256 (,$demoKey)
try {
    $mac1 = [BitConverter]::ToString($hmac.ComputeHash($demoMessage)).Replace('-', '')
    $mac2 = [BitConverter]::ToString($hmac.ComputeHash([Text.Encoding]::UTF8.GetBytes('preview=124;project=demo'))).Replace('-', '')
    [pscustomobject]@{ MacChangeSiMessageChange = ($mac1 -cne $mac2) }
} finally { $hmac.Dispose() }
```

**Résultat attendu :** `True`. Dans EduPilot, le vrai HMAC est calculé sur une représentation canonique plus riche ; ne pas essayer de reconstruire le MAC réel en concaténant quelques champs.

### Vérification des empreintes Docker sans révéler de secrets

```powershell
# Inspecter seulement les identifiants de référence des images locales.
docker image ls --digests --format '{{.Repository}} | {{.Tag}} | {{.Digest}}' |
  Select-String -Pattern 'edupilot|robot'
```

**À retenir :** `image@sha256:...` fixe une identité d'image ; il ne constitue ni un scan de vulnérabilités ni une signature de provenance.

## 23. Scénario fil rouge : de la demande métier au rapport

```mermaid
sequenceDiagram
    autonumber
    actor M as Analyste métier
    participant W as Angular
    participant AI as EduPilot-ai
    participant DB as PostgreSQL
    participant R as Runner
    M->>W: Choisit des capacités métier
    W->>AI: GET design-eligibility / capabilities
    AI->>DB: Lit catalogue logique/version
    AI-->>W: DESIGN_READY
    W->>AI: POST deterministic-previews
    AI->>AI: Mapping fermé + assemblage + HMAC
    AI->>DB: Sauvegarde preuve schéma 2
    AI-->>W: Preview VALID / ASSEMBLED
    W->>AI: POST scenarios/from-deterministic-preview
    AI->>AI: HMAC + acteur + reconstruction + TTL
    AI->>DB: DRAFT et provenance atomiques
    AI-->>W: Version DRAFT
    M->>W: Vérifie le contenu et approuve
    W->>AI: POST business-validation + hash attendu
    AI->>DB: Audit et idempotence
    Note over AI,R: Frontière : opérations techniques V4
    W->>AI: POST robot-source / publish / executions
    AI->>AI: Permissions + certification V4 + source publiée
    AI->>R: Autorisation HMAC courte + token
    R->>R: Anti-rejeu + snapshot octets + digest image
    R-->>AI: Exécution / rapports scellés
    AI-->>W: Métadonnées de rapport
    W->>W: Vérification SHA-256 et taille
```

**Exemple de refus attendu :** le métier a validé le DRAFT à 10:00, mais la V4 est expirée à 10:20. À 10:21, l'approbation demeure dans l'audit ; la préparation physique ne peut pas être admise sur la base de cette V4 expirée. Il faut une certification explicite fraîche, pas modifier la preuve de conception.

### Points de contrôle à mémoriser

| Étape | Ce qui est lié | Protection |
|---|---|---|
| Preview | Projet, acteur, intention, plan, catalogue, dates | HMAC schéma 2 + reconstruction |
| DRAFT | Preview consommée et version créée | Transaction + verrouillage + idempotence |
| Validation métier | Contenu effectivement relu | `expectedContentHash` + permission |
| Préparation | Source régénérée et approbation | V4 actuelle + audit SHA/taille |
| Publication | Source et artefact durables | Écriture atomique + relecture |
| Exécution | Version publiée, ressources, image | V4 + HMAC Runner + anti-rejeu |
| Rapport | Octets et métadonnées | Sceau Runner + SHA/taille côté Angular |

## 24. Menaces concrètes et protections : comment raisonner comme un auditeur

```mermaid
flowchart LR
    ATT[Attaque envisagée] --> WHAT{Quel objet est falsifié ?}
    WHAT -->|Identité / projet| ACCESS[Permissions serveur]
    WHAT -->|Preview / plan| PROOF[HMAC + reconstruction]
    WHAT -->|Ressource / image| V4[V4 + digest + snapshot]
    WHAT -->|Autorisation répétée| REPLAY[Marqueur anti-rejeu]
    WHAT -->|Rapport| REPORT[Sceau + hash + taille]
    WHAT -->|HTML actif| HTML[Origine isolée / CSP\nRisque résiduel]
```

| Tentative | Exemple | Défense documentée | Limite à surveiller |
|---|---|---|---|
| Usurpation | `X-Actor-Id` forgé dans une requête | Rejet sur contrôleurs concernés | Pas un filtre global |
| Accès interprojet | Version du projet B sous URL du projet A | Contrôles de portée et FK | Routes legacy à inventorier |
| Altération DB | Modifier le plan et son hash non secret | HMAC schéma 2 + reconstruction | Backend détenteur de clé compromis |
| TOCTOU | Remplacer un fichier après sa vérification | Snapshot des octets + attributs stables | Stockage cible à qualifier |
| Rejeu | Envoyer deux fois l'autorisation Runner | Marqueur atomique consommé une fois | Partage entre réplicas non démontré |
| Image substituée | Utiliser un tag pointant ailleurs | Référence `@digest` + `RepoDigests` | Image certifiée ≠ image sans vulnérabilité |
| XSS dans rapport | HTML Robot contenant du script | Téléchargement vérifié sur parcours versionné | Vue historique et origine à durcir |
| SSRF | URL technique vers réseau interne non autorisé | Validation URL + allowlist | DNS rebinding / egress à qualifier |

### Commande de repérage des routes historiques (lecture seule)

```powershell
Get-ChildItem .\EduPilot-ai\src\main\java -Recurse -Filter '*Controller.java' |
  Select-String -Pattern 'robot-scenarios|robot-executions|test-projects' |
  Select-Object Path, LineNumber, Line
```

**Interprétation :** cette commande localise des déclarations de routes ; elle ne prouve pas qu'elles sont protégées. Pour chacune, suivre le contrôleur, les services appelés et les filtres applicables.

## 25. Docker : comprendre les deux niveaux d'isolation

```mermaid
flowchart TB
    HOST[Hôte Docker Desktop]
    DAEMON[Docker daemon]
    RUN[Conteneur Runner\nAccès docker.sock]
    VERIFY[Conteneur de vérification\nnetwork none / RO / cap drop]
    ROBOT[Conteneur Robot\nrootfs RO / cap drop / quotas]
    TARGET[Application cible]
    HOST --> DAEMON
    RUN -->|socket privilégié| DAEMON
    DAEMON --> VERIFY
    DAEMON --> ROBOT
    ROBOT -->|réseau configuré| TARGET
    classDef risk fill:#fff1f2,stroke:#be123c,color:#881337
    class RUN,DAEMON risk
```

**Point critique :** `--read-only`, `--cap-drop=ALL` et `--security-opt=no-new-privileges` peuvent limiter un **conteneur enfant**. Ils ne rendent pas inoffensif le **Runner parent** s'il dispose d'un socket Docker lui permettant de commander le démon.

### Contrôle des conteneurs existants, sans démarrage

```powershell
# Ne montre ni variables d'environnement ni secrets.
docker ps --filter 'label=com.docker.compose.project=edupilot-p37' `
  --format '{{.Names}} | {{.Image}} | {{.Status}}'
```

```powershell
# Remplacer uniquement par le nom réellement constaté ci-dessus.
$RunnerContainer = '<nom-du-runner-existant>'
docker inspect --format '{{range .Mounts}}{{println .Destination .RW}}{{end}}' $RunnerContainer
```

**Résultat à examiner :** présence éventuelle de `/var/run/docker.sock` et modes RO/RW. Une sortie vide ou un Runner absent n'autorise pas à démarrer un conteneur pour les besoins de l'atelier.

## 26. Durées, rejeu et idempotence : trois notions différentes

```mermaid
flowchart LR
    PREVIEW[Preview non consommée\nTTL 10 min par défaut] -->|Consommation unique| DRAFT[DRAFT persistant]
    CERT[V4 fraîche\n15 min émises par défaut] -->|Admission technique| EXE[Exécution autorisée]
    AUTH[Autorisation Runner\n30 s par défaut] -->|Consommation anti-rejeu| EXE
    DRAFT -->|Même commande rejouée| SAME[Retour idempotent\npas de second DRAFT]
```

| Notion | Question à laquelle elle répond | Exemple |
|---|---|---|
| TTL | La preuve est-elle encore admissible maintenant ? | Preview non consommée après 10 minutes |
| Anti-rejeu | Cette autorisation unique a-t-elle déjà été consommée ? | Deux demandes Runner avec le même UUID |
| Idempotence | La même commande peut-elle être répétée sans effet doublé ? | Réponse HTTP perdue après création d'un DRAFT |

**Cas subtil :** une Preview déjà consommée peut être relue ou retrouver son résultat idempotent après son TTL ; cela ne donne pas le droit de créer une nouvelle version à partir d'une Preview expirée.

## 27. Parcours de diagnostic PowerShell — en lecture seule

Ces commandes complètent les ateliers A à G du chapitre 15. Elles ne créent ni secret, ni certification, ni scénario.

### 27.1 Vérifier le code réellement étudié

```powershell
Set-Location 'D:\dev\IA\EduPilot-project'
git rev-parse HEAD
git status -sb
```

**Attendu pour le guide d'origine :** `d7e624c654f1790cbb986d6b5e0d07e50e46feed` si aucun commit ultérieur n'a été fait. Un état différent signifie qu'il faut requalifier les chemins et comportements, pas supposer la documentation toujours exacte.

### 27.2 Identifier les fichiers de sécurité sans les ouvrir tous

```powershell
Get-ChildItem .\EduPilot-ai\src\main\java -Recurse -File |
  Where-Object { $_.Name -match 'Security|Filter|Authorization|Certification|Proof|Verifier|Preview' } |
  Select-Object -ExpandProperty FullName
```

### 27.3 Vérifier les migrations présentes dans le dépôt

```powershell
Get-ChildItem .\EduPilot-ai\src\main\resources\db\test-platform -Filter 'V*__*.sql' |
  Sort-Object Name | Select-Object -ExpandProperty Name
```

**Limite :** la présence de `V13` sur disque ne prouve pas son application. L'atelier SQL D du chapitre 15 sert à vérifier l'état de la base, avec accès autorisé.

### 27.4 Contrôler la syntaxe Compose sans exposer les interpolations

```powershell
# À exécuter seulement si le fichier d'environnement et les chemins requis existent déjà.
docker compose -p edupilot-p37 --env-file integration/.env.integration `
  -f docker-compose.integration.yml -f docker-compose.p37.e2e.yml config --quiet
if ($LASTEXITCODE -eq 0) { 'CONFIG_COMPOSE_VALIDE' } else { 'CONFIG_COMPOSE_INVALIDE_OU_PREREQUIS_MANQUANT' }
```

**Limite :** ne prouve ni le démarrage, ni les ACL des secrets, ni la sécurité du démon.

### 27.5 Inspecter les tests de sécurité sans les exécuter

```powershell
Get-ChildItem .\EduPilot-ai\src\test, .\EduPilot-robot-runner\src\test -Recurse -Filter '*Test.java' |
  Where-Object { $_.Name -match 'Security|Authorization|Certification|Proof|Integrity|Snapshot|LogicalDesign|Admission' } |
  Select-Object -ExpandProperty Name | Sort-Object -Unique
```

**Limite :** fichiers présents ≠ tests exécutés ni PASS. Pour les exécuter, consulter les prérequis de l'atelier F et isoler les tests opt-in.

## 28. Exercices de compréhension et corrigés

**Exercice 1 — Token valide, permission absente.** Un opérateur possède le token administratif mais pas `PUBLISH_SCENARIO`. Peut-il publier ? **Non** : la permission métier reste exigée pour le parcours déterministe.

**Exercice 2 — Signature V4 valide mais expirée.** Le catalogue est-il utilisable pour créer une Preview schéma 2 ? **Potentiellement oui** si `DESIGN_READY` et les permissions de conception sont satisfaites. Pour une nouvelle préparation technique, **non** sans V4 actuelle.

**Exercice 3 — SHA identique après téléchargement.** Le rapport est-il sans risque XSS ? **Non** : l'intégrité des octets ne neutralise pas le contenu actif d'un HTML.

**Exercice 4 — Deux pods Runner, deux volumes anti-rejeu indépendants.** Une autorisation peut-elle être consommée deux fois ? **Le contrôle global n'est pas garanti** ; il faut une coordination atomique partagée.

**Exercice 5 — Docker image digest identique.** Peut-on conclure qu'il n'y a aucune vulnérabilité ? **Non** : le digest identifie les octets ; il ne remplace pas analyse de vulnérabilités et provenance.

**Exercice 6 — `UNKNOWN` après timeout réseau.** Faut-il automatiquement relancer Robot ? **Non** : la première exécution a pu démarrer. Investiguer et utiliser le contrat de replay prévu.

## 29. Parcours de lecture recommandé sur cinq séances

| Séance | Durée indicative | Lire | Manipulation sûre | Compétence visée |
|---|---:|---|---|---|
| 1 — Frontières de confiance | 45 min | §§2–3, 20–21 | Recherche des filtres et permissions | Distinguer token, identité, autorisation |
| 2 — Preuves cryptographiques | 60 min | §§4–6, 22–23 | Démonstrations SHA/HMAC fictif | Comprendre HMAC schéma 2 vs V4 Ed25519 |
| 3 — Workflow et stockage | 50 min | §§7–8, 23–24, 26 | Lecture des classes et migrations | Expliquer transactions, idempotence et anti-rejeu |
| 4 — Runner et rapports | 50 min | §§8–9, 12, 25 | `docker ps` / inspection ciblée | Identifier socket, TOCTOU, digest et HTML actif |
| 5 — Audit et production | 60 min | §§10–15, 27–28 | Vérifications Git/Compose/tests | Distinguer preuve statique, test et déploiement |

## 30. Fiche mémo : quel contrôle vérifie quoi ?

| Contrôle | Question | Classe ou mécanisme à examiner | Ne garantit pas |
|---|---|---|---|
| Filtre admin | Mutation autorisée à franchir l'entrée ? | `AdminMutationFilter` | Permission projet |
| Identité/permissions | Quel acteur serveur agit sur quel projet ? | `LocalDraftSecurity`, `ProjectAccessGuard` | Authentification réelle en P3.7 |
| Admission logique | Peut-on concevoir maintenant ? | `DesignCatalogService` | Ressources physiques certifiées |
| HMAC Preview | La preuve logique est-elle authentique ? | `DeterministicPreviewCodec`, `ProofVerifier` | Approbation humaine |
| Validation métier | Ce contenu précis a-t-il été approuvé ? | `ScenarioBusinessValidationService` | Droit d'exécuter |
| Certification V4 | Quels octets/ressources ont été attestés ? | `CertificationVerifier` | Innocuité des corps Robot |
| Publication | L'artefact est-il écrit et relu correctement ? | `ScenarioPublicationService`, `RobotSuitePublisher` | Certification future permanente |
| Admission exécution | Peut-on lancer cette version maintenant ? | `ScenarioExecutionAdmissionService` | Absence de panne réseau |
| Anti-rejeu | Autorisation déjà consommée ? | `VerifiedRequestAuthorizer` | Coordination multi-pods sans stockage partagé |
| Intégrité rapport | Octets conformes au sceau/métadonnées ? | `ReportIntegrityService`, `verified-report.ts` | HTML inoffensif |

> **Dernier principe :** ne jamais contourner un refus cryptographique ou d'autorisation pour « faire passer » un atelier. Un refus précis est un résultat de sécurité utile, pas nécessairement un dysfonctionnement.

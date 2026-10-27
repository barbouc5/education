# EduPilot 6.3.3 — Registre déterministe et éligibilité du catalogue certifié

## Périmètre

Cette phase ajoute deux garde-fous en lecture seule avant toute utilisation d'un catalogue pour
une génération :

1. un registre fermé reliant les capacités métier reconnues aux signatures Robot exactes ;
2. une vérification de l'éligibilité du snapshot courant par rapport au cycle de certification V4.

Elle ne modifie ni le catalogue, ni les ressources Robot, ni les signatures de certification. Elle
n'ajoute aucune migration et ne raccorde pas le mapping métier au générateur historique.

## Registre de capacités

`RobotCapabilityRegistry`, version `6.3.3`, contient uniquement les bindings suivants :

| Capacité métier | Mot-clé exact | Signature |
|---|---|---|
| `NAVIGATION` | `Aller a la page EduPilot` | `path`, `ROUTE`, requis, 32 caractères, valeur autorisée par le catalogue |
| `PAGE_TITLE_VERIFICATION` | `Verifier le titre de page` | `title`, `TEXT`, requis, 120 caractères, texte non vide |
| `SHELL_VERIFICATION` | `Verifier le shell EduPilot` | aucun argument |

Le mapper conserve ses règles déterministes d'extraction, mais le nom du mot-clé, l'arité, les
types, les longueurs et les politiques de valeurs proviennent exclusivement de ce registre. Une
valeur fournie par le LLM, le RAG ou un client ne peut ni ajouter un binding, ni remplacer son nom.
Une capacité hors registre reste `CAPABILITY_MISSING`; une signature ou une valeur incompatible
reste `ARGUMENT_INVALID`.

## Manifeste V4 commun

`RobotCatalogManifestFactory` construit la forme canonique déjà utilisée par la certification V4 :

- ressources actives : `relativePath` ;
- mots-clés actifs : `name` et liste ordonnée des noms d'arguments.

La fabrique accepte soit la vue administrative, soit le snapshot de génération. La méthode
historique de `RobotCatalogCertificationService` délègue à cette fabrique afin de préserver le
format et les empreintes existants. La promotion des preuves physiques l'utilise également.

## Conditions d'éligibilité

`CertifiedCatalogEligibilityService` ne possède aucune dépendance d'écriture et ne contacte ni le
Runner, ni Ollama. Il accepte un catalogue seulement lorsque tous les contrôles suivants passent :

1. projet demandé, vue administrative, profil et snapshot cohérents ;
2. version de configuration identique ;
3. projet autorisé pour Robot (`robotConfigured`) ;
4. profil actif (`catalogConfigured` et `resourcesConfigured`) ;
5. validation enregistrée sur la version courante ;
6. activation présente et non antérieure à la validation ;
7. manifeste du snapshot identique au manifeste administratif ;
8. certification V4 persistée pour le projet et la version exacts ;
9. certification non expirée et empreinte du manifeste identique ;
10. rapport JSON cohérent avec la ligne persistée (projet, version, dates, nonce et manifeste) ;
11. attestation entièrement revérifiée par `CertificationVerifier`, signature Ed25519 comprise ;
12. empreinte persistée de l'attestation exacte ;
13. SHA-256 et date de preuve physique présents pour chaque ressource active ;
14. ensemble et SHA-256 identiques dans la vue administrative, le snapshot de génération et
    l'attestation, avec preuve physique promue après la vérification Runner.

Les refus utilisent `CatalogEligibilityStatus`. Ils restent distincts des diagnostics métier
`CAPABILITY_MISSING`, `AMBIGUOUS` et `ARGUMENT_INVALID`. Aucune erreur de certification n'est donc
transformée en absence de capacité.

## Contrats et consommateurs

`ProjectRobotCatalogService.loadRequiredForGeneration()` conserve d'abord ses contrôles
structurels historiques puis applique l'éligibilité V4. Ses consommateurs sont :

- `TestSpecificationAnalysisService`, avant récupération RAG et appel Ollama ;
- `BusinessKnowledgeRetrievalService` dans son entrée projet/version ;
- `RobotScenarioGenerationService`, avant tout appel Ollama et toute publication ;
- `RobotScenarioManagementService` pour créer une version et pour publier une version existante.

Les lectures de scénarios (`list`, `get`, `versions`, `version`) ne sont pas affectées. Une erreur
d'éligibilité conserve HTTP 409 et le code historique
`PROJECT_ROBOT_CATALOG_UNAVAILABLE`. Le champ nullable `catalogEligibilityStatus` est ajouté à la
réponse lorsque le refus provient du nouveau contrôle. Le message interne et les empreintes ne sont
pas exposés.

## Durée de validité : limitation actuelle

L'état actif V3 du catalogue est durable, tandis que l'attestation Runner V4 est temporaire. La
configuration actuelle du Runner fixe sa durée à 15 minutes. La phase 6.3.3 ne modifie pas cette
durée et refuse strictement toute attestation expirée.

Conséquence opérationnelle : après l'expiration, une nouvelle certification V4 puis une nouvelle
promotion des preuves physiques sont nécessaires avant une génération, une création de version ou
une publication. Cette contrainte est volontairement visible plutôt que contournée. Une évolution
ultérieure devra définir séparément un certificat opérationnel durable ou un renouvellement sûr,
avec menace, durée et procédure d'exploitation validées ; elle ne doit pas réinterpréter une
attestation expirée comme valide.

## Diagnostics principaux

- `CATALOG_PROJECT_MISMATCH`
- `CATALOG_PROJECT_ROBOT_NOT_CONFIGURED`
- `CATALOG_PROFILE_INACTIVE`
- `CATALOG_VALIDATION_MISSING` / `CATALOG_VALIDATION_OBSOLETE`
- `CATALOG_ACTIVATION_MISSING`
- `CATALOG_CERTIFICATION_MISSING` / `CATALOG_CERTIFICATION_EXPIRED`
- `CATALOG_CERTIFICATION_VERSION_MISMATCH`
- `CATALOG_MANIFEST_MISMATCH`
- `CATALOG_ATTESTATION_INVALID`
- `CATALOG_PHYSICAL_PROOF_MISSING` / `CATALOG_PHYSICAL_PROOF_MISMATCH`

## Validation

Depuis `EduPilot-ai`, avec Java 21 et Maven 3.9.16 :

```powershell
mvn -DskipTests compile

mvn "-Dtest=CertifiedCatalogEligibilityServiceTest,RobotCapabilityRegistryTest,ProjectRobotCatalogServiceTest,CertificationRepositoryTest,RobotCatalogCertificationServiceTest,RobotCatalogPhysicalProofServiceTest,CertificationVerifierTest,TestSpecificationExceptionHandlerTest,RobotScenarioControllerTest" test

mvn "-Dtest=com.scholarmba.ai.robot.specification.*Test" test

mvn "-Dtest=RobotScenarioGenerationServiceTest,RobotScenarioManagementServiceTest,BusinessKnowledgeRetrievalServiceTest" test
```

Le test PostgreSQL isolé est facultatif dans le premier passage et nécessite Docker/Testcontainers :

```powershell
mvn "-Dtest=CertificationRepositoryPostgresIntegrationTest" test
```

Il utilise une base Testcontainers éphémère et ne doit jamais pointer vers `edupilot-it`.

## Critères couverts

- catalogue actif et certifié accepté ;
- catalogue actif non certifié ou attestation expirée refusés ;
- autre version, autre projet ou manifeste différent refusés ;
- ressource sans preuve ou modifiée après certification refusée ;
- signature V4 revérifiée ;
- mot-clé absent et signature invalide diagnostiqués sans invention ;
- snapshots de deux projets isolés ;
- aucune certification automatique et aucun appel Ollama après refus ;
- aucun mapping partiel autorisé à générer ;
- HTTP 409 et code d'erreur historique préservés.

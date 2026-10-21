# Phase 5.5.4 — validation d’intégration et de résilience

Date des preuves : 17–18 octobre 2026. Périmètre exclusif : projet Docker Compose `edupilot-it` et sa base PostgreSQL isolée.

## Décision

**GO limité à `edupilot-it`.** La persistance versionnée, l’idempotence et la conservation des preuves de rapports sont validées pour cet environnement. Ce GO ne vaut ni déploiement, ni validation de l’environnement EduPilot principal.

`PUBLISHED` désigne une version de scénario immuable et physiquement publiée. `PASSED`/`FAILED` désignent le résultat d’une exécution. Ces états ne valent pas, à eux seuls, « certifié fonctionnellement » : cette dernière notion reste rattachée au processus de catalogue/certification Robot, distinct du résultat d’un scénario.

## Preuves réalisées

| Contrôle | Résultat |
|---|---|
| Syntaxe PowerShell | PASS |
| Auto-tests PowerShell | 11 PASS, 0 FAIL |
| Contrôles API historiques | 5 PASS, 0 FAIL |
| Exécution d’une version `PUBLISHED` | PASS |
| Exécution d’une version `DRAFT` | refus HTTP 409 |
| V1 | `PASSED` |
| V2 volontairement invalide | `FAILED` attendu |
| Idempotence séquentielle | PASS |
| Idempotence concurrente | PASS |
| Une seule exécution persistée pour une clé | PASS |
| Réutilisation incompatible de clé | HTTP 409, aucun lancement supplémentaire |
| Redémarrage du Runner d’intégration | effectué |
| Absence de promotion injustifiée vers `PASSED` | PASS |
| Métadonnées après redémarrage | les trois rapports retrouvés |
| Fichiers physiques après redémarrage | `report.html`, `log.html`, `output.xml` présents et non vides |

Identifiants de preuve :

| Élément | Identifiant |
|---|---|
| Projet | `00000000-0000-0000-0000-000000000001` |
| Scénario | `2eb118d1-9aa3-4a90-9e15-f962d28303e2` |
| Version V1 | `2d26349f-c2c3-48d7-ab39-1899180ff076` |
| Version V2 | `c2ce6d2c-8da8-4c73-973a-c09a508e70b1` |
| Exécution V2 | `63b7912d-390a-4798-8fa5-188200b53e7c` |
| Exécution Runner V2 | `c43917dd-0aa2-4199-9967-4bf53dbd808f` |

Les métadonnées persistées de V2 comprennent `REPORT_HTML`, `LOG_HTML` et `OUTPUT_XML`, avec référence opaque, SHA-256 et taille. Elles ont été retrouvées après redémarrage.

## Limites connues

- Une panne pendant une exécution en cours, un timeout réseau ambigu et la récupération après perte d’état Runner ne sont pas intégralement validés par ces preuves.
- Le Runner conserve son état d’exécution en mémoire : après redémarrage, la persistance AI n’invente pas un résultat. La présence physique de fichiers ne doit pas entraîner une promotion automatique vers `PASSED`.
- Les migrations V5–V7 et ces preuves concernent uniquement `edupilot-it`; aucune conclusion n’est tirée pour le PostgreSQL ou les volumes de l’environnement principal.

## Références techniques

- API versionnée : `VersionedRobotExecutionController`, `VersionedRobotExecutionService`.
- Persistance : migrations V5, V6 et V7 sous `EduPilot-ai/src/main/resources/db/test-platform/`.
- Procédure reproductible : [guide d’intégration](../integration/README.md).

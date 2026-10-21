# Phase 5.6.1 — historique des exécutions

Statut : implémenté dans le code, **non déployé**.

## API lecture seule

`GET /api/test-projects/{projectId}/robot-executions`

Filtres optionnels : `scenarioId`, `versionId`, `environmentId`, `status`, `from`, `to`. Pagination : `page=0`, `size=25`, maximum `100`. Tris autorisés : `queuedAt`, `startedAt`, `finishedAt`, `status`, avec direction `asc|desc`; le tri secondaire est toujours `id ASC`.

Réponse : `content`, `page`, `size`, `totalElements`, `sort`. Toutes les requêtes imposent `projectId` dans le prédicat SQL ; les paramètres ne permettent pas de sortir de cette portée. L’ancien endpoint de liste par scénario est inchangé.

L’écran `/execution-history` d’`EduPilot-test-web` filtre, pagine et présente le détail d’une exécution ainsi que ses métadonnées de rapports. Il est strictement en lecture seule et n’utilise aucun token administrateur.

Les durées sont calculées seulement lorsque `startedAt` et `finishedAt` existent. Les rapports affichés sont leurs métadonnées persistées ; aucune interprétation de résultats par étape n’est réalisée.

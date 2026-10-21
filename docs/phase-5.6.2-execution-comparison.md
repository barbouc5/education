# Phase 5.6.2 — comparaison d’exécutions Robot

## Périmètre

Cette phase ajoute une consultation strictement en lecture seule de deux exécutions déjà persistées :

`GET /api/test-projects/{projectId}/robot-executions/compare?left={executionId}&right={executionId}`

Les deux identifiants doivent être des UUID distincts. Chaque exécution est relue avec le `projectId` demandé : une exécution absente ou appartenant à un autre projet produit `404`; des paramètres absents, invalides ou identiques produisent `400`.

La réponse contient deux instantanés (`left`, `right`), les différences persistées et une synthèse. Elle compare le scénario/version, environnement, statuts, dates, durée calculée, configuration de catalogue, empreintes de plan et source, code/message d’erreur tronqué à 1 000 caractères et métadonnées de rapports. Les empreintes du plan sont calculées à la lecture depuis le plan JSON persistant ; l’empreinte du source est celle stockée avec la version.

Les rapports ne sont pas lus, téléchargés ou analysés : `PERSISTED_METADATA` signifie uniquement qu’une métadonnée a été enregistrée. L’absence d’une métadonnée est inconnue, et ne permet d’inférer ni succès ni échec Robot.

## Interface

`/execution-history` permet de sélectionner au plus deux exécutions. La sélection survit à la pagination, est explicitement effacée lors d’un changement de filtres/projet et conduit à `/execution-history/compare`. L’écran affiche deux colonnes et met en évidence les champs différents. Aucun rejeu, rafraîchissement, suppression ou appel administratif n’est introduit.

## Sécurité et intégrité

- Tous les accès passent par les recherches project-scoped existantes.
- La comparaison n’appelle ni Runner ni méthode d’écriture des repositories.
- Aucun schéma ni migration V1–V7 n’est modifié.
- Les références de rapports restent opaques ; aucun chemin physique n’est accepté du navigateur.

## Validation contrôlée dans `edupilot-it`

Après revue et déploiement explicite du seul service `ai`, sans créer une exécution :

```powershell
$project = '00000000-0000-0000-0000-000000000001'
$left = 'd8aca9e0-e486-47aa-a7f1-1f2d09f9b0ec'
$right = '63b7912d-390a-4798-8fa5-188200b53e7c'
Invoke-RestMethod -Uri "http://localhost:18082/api/test-projects/$project/robot-executions/compare?left=$left&right=$right"
```

La requête ne démarre ni ne rafraîchit le Runner. Elle doit retourner les deux instantanés et, notamment, la différence `status` entre V1 `PASSED` et V2 `FAILED`.

## Amélioration ergonomique 5.6.2.1

L’écran Angular conserve la même route et le même contrat API, mais organise désormais la comparaison pour un analyste métier :

- deux cartes, dans l’ordre choisi (`Référence`, puis `Comparaison`), avec résultat français, date locale, durée et environnement abrégé ;
- une synthèse métier des différences de résultat, version, durée, environnement, plan, source Robot et catalogue ;
- un tableau détaillé lisible avec état `Identique` ou `Différent` ;
- un tableau de métadonnées pour Rapport HTML, Journal HTML et Résultat XML ; la formulation est volontairement « Métadonnées enregistrées », jamais « Rapport disponible » ;
- des détails techniques repliables (UUID, ISO, SHA-256, codes et messages) avec copie optionnelle via le presse-papiers du navigateur.

Les dates sont formatées dans le fuseau local du navigateur. Les valeurs nulles, invalides ou absentes sont affichées comme indisponibles. Les changements d’empreintes indiquent uniquement que le contenu persistant comparé diffère : l’interface ne déduit ni les étapes modifiées ni la cause d’un échec. Elle ne lit ni HTML ni XML et ne crée aucun nouveau lien de téléchargement.

La sélection dans l’historique reste inchangée : elle survit à une pagination, mais est explicitement effacée lors d’un changement de filtre ou de projet.

Pour une validation contrôlée sur `edupilot-it`, après revue, reconstruire uniquement l’interface puis ouvrir `http://localhost:14300/execution-history`, sélectionner V1 puis V2 et choisir « Comparer les exécutions » :

```powershell
docker compose -p edupilot-it --env-file .\integration\.env.integration -f .\docker-compose.integration.yml build test-web
docker compose -p edupilot-it --env-file .\integration\.env.integration -f .\docker-compose.integration.yml up -d --no-deps test-web
```

Aucune exécution Robot n’est créée par ce parcours. Vérifier visuellement le statut `Réussi → Échec`, `V1 → V2`, les métadonnées de trois rapports déjà persistées et l’ouverture des détails techniques.

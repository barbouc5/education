# EduPilot Test Web

Interface Angular dédiée aux Business Analysts pour gérer les scénarios de test Robot Framework.

## Développement local

EduPilot-ai doit être accessible sur `http://localhost:8082`.

```bash
npm ci
npm start
```

L'application est disponible sur `http://localhost:4300/scenarios`. Le proxy local transmet les API de génération et d'exécution à EduPilot-ai.

Une exécution n'est proposée que lorsque la génération retourne `published: true` et un nom de suite `.robot` valide. L'état est ensuite actualisé toutes les deux secondes, sans requêtes concurrentes, pendant dix minutes au maximum. Les rapports HTML sont ouverts depuis un Blob dans un nouvel onglet et ne sont jamais injectés dans la page Angular.

Le navigateur ne contacte jamais directement EduPilot-robot-runner et ne connaît pas son jeton.

La structure `features` est destinée à accueillir les futurs espaces Projets, Environnements, Campagnes et Modeler.

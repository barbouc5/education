# Scholar MBA AI Module

Ce module Spring Boot (`scholar-mba-ai`) est dédié aux fonctionnalités d'intelligence artificielle pour le projet Scholar MBA.

## Technologies

*   Spring Boot 3.3
*   Java 21
*   Spring Web
*   Lombok
*   Spring Validation
*   OpenAPI / Swagger (springdoc-openapi)
*   Spring WebFlux (pour WebClient)

## Architecture

Le module suit une architecture standard Spring Boot avec les packages suivants :

*   `com.scholarmba.ai.controller` : Contient les contrôleurs REST.
*   `com.scholarmba.ai.service` : Contient la logique métier.
*   `com.scholarmba.ai.dto` : Contient les objets de transfert de données.
*   `com.scholarmba.ai.config` : Contient les configurations spécifiques au module.
*   `com.scholarmba.ai.client` : Contient les clients pour les services externes (ex: OpenAI).
*   `com.scholarmba.ai.exception` : Contient les classes d'exception personnalisées.

## Endpoint de test

Un endpoint de test est disponible pour la génération de commentaires :

**POST** `/api/commentaires`

**Entrée (JSON) :**

```json
{
  "nomEleve": "Adam",
  "moyenne": 15.5,
  "matiere": "Mathématiques"
}
```

**Sortie (JSON) :**

```json
{
  "commentaire": "Excellent travail..."
}
```

## Démarrage du module

Pour démarrer le module, assurez-vous d'avoir Maven et Java 21 installés.

### Compilation et installation

```bash
mvn clean install
```

### Exécution

```bash
mvn spring-boot:run
```

Le module sera accessible sur `http://localhost:8082`.
La documentation Swagger UI sera disponible sur `http://localhost:8082/swagger-ui.html`.
Les spécifications OpenAPI seront disponibles sur `http://localhost:8082/v3/api-docs`.

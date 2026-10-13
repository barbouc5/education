# Setup Local - Scholar MBA

## Prérequis

1. **Java 21** - Télécharger depuis oracle.com ou openjdk.java.net
   ```
   java -version  # Vérifier Java 21
   ```

2. **PostgreSQL 15+**
   - Télécharger depuis postgresql.org
   - Installer et démarrer le service

3. **Maven 3.8+**
   - Télécharger depuis maven.apache.org
   - Ajouter `bin/` au PATH

## Configuration Base de Données

### 1. Créer la base de données
```sql
psql -U postgres
CREATE DATABASE scholar_ai ENCODING 'UTF8';
```

### 2. Vérifier la connexion
```
jdbc:postgresql://localhost:5432/scholar_ai
Utilisateur: postgres
Mot de passe: postgres  (par défaut)
```

## Démarrer le Backend

```bash
cd scholar-ia-backend

# Compilation et test
mvn clean compile

# Démarrer l'application
mvn spring-boot:run

# L'appli démarre sur http://localhost:8080
```

## Endpoints Principaux

```
GET  /api/students              - Liste tous les élèves
GET  /api/students/{id}         - Un élève par ID
POST /api/students              - Créer un élève
PUT  /api/students/{id}         - Modifier un élève
DELETE /api/students/{id}       - Supprimer un élève

GET  /api/report-cards/{studentId}  - Bulletin d'un élève
GET  /api/report-cards/student/{studentId}/all - Tous les bulletins
```

## Architecture

- **Database:** PostgreSQL (schema géré par Flyway)
- **ORM:** Spring Data JPA + Hibernate
- **Migrations:** Flyway (V1__init.sql, V2__seed_data.sql)

## Données de Test

La migration V2__seed_data.sql crée automatiquement:
- 4 classes (3A, 3B, 2A, 2B)
- 14 élèves avec leurs notes
- 3 bulletins générés

## Prochaines Étapes

- [ ] Phase 1: Auth JWT + Spring Security
- [ ] Phase 2: Pipeline IA enrichi + Redis
- [ ] Phase 3: Microservices
- [ ] Phase 4: Monitoring & Observabilité

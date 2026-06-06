
# Scholar MBA Backend

Plateforme EdTech pour génération automatique de bulletins scolaires avec IA.

## Stack Technique

- **Java 21** + Spring Boot 3.3
- **PostgreSQL** (ORM: Spring Data JPA + Hibernate)
- **Flyway** (Database migrations)
- **Ollama** (IA générative - Gemma 2:2B)

## Architecture

```
Schema PostgreSQL
├── classroom   → Classes scolaires
├── student     → Élèves
├── grade       → Notes par discipline
└── report_card → Bulletins générés
```

## Services

| Service | Responsabilité |
|---------|-----------------|
| StudentService | CRUD élèves, récupération données |
| GradeService | Gestion des notes, calcul moyennes |
| ReportCardService | Génération bulletins avec IA |
| AICommentService | Génération commentaires pédagogiques |

## Controllers

```
GET    /api/students                 - Tous les élèves
GET    /api/students/{id}            - Un élève
POST   /api/students                 - Créer élève
PUT    /api/students/{id}            - Modifier élève
DELETE /api/students/{id}            - Supprimer élève

GET    /api/report-cards/{studentId}              - Bulletin élève
GET    /api/report-cards/student/{studentId}/all - Tous les bulletins
POST   /api/report-cards                          - Créer bulletin
GET    /api/report-cards/classroom/{classroomId} - Bulletins classe
```

## Base de Données

**Connexion:**
```
jdbc:postgresql://localhost:5432/scholar_ai
Utilisateur: postgres
Mot de passe: postgres
```

**Migrations Flyway:**
- `V1__init.sql` - Schéma initial
- `V2__seed_data.sql` - Données de test

## Installation

1. **Créer la base de données PostgreSQL**
   ```sql
   psql -U postgres
   CREATE DATABASE scholar_ai ENCODING 'UTF8';
   ```

2. **Compiler**
   ```bash
   mvn clean compile
   ```

3. **Démarrer l'application**
   ```bash
   mvn spring-boot:run
   ```
   L'app démarre sur `http://localhost:8080`

4. **Vérifier la migration Flyway**
   - Tables créées automatiquement au démarrage
   - Données de test insérées (4 classes, 14 élèves, 3 bulletins)

## Configuration

Éditer `application.yml`:
```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/scholar_ai
    username: postgres
    password: postgres
```

## Prochaines Phases

- **Phase 1:** ✅ Base de données + Services
- **Phase 2:** Auth JWT + Pipeline IA enrichi
- **Phase 3:** Microservices
- **Phase 4:** Monitoring & Observabilité

Voir `SETUP_LOCAL.md` pour instructions détaillées.

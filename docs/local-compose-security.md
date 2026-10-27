# Sécurité locale Docker Compose

Docker Compose active le mock d'identité uniquement pour le profil Spring `local` du service `ai`. Il utilise l'acteur fixe `00000000-0000-0000-0000-000000000002`, le projet `00000000-0000-0000-0000-000000000001` et les permissions `PROJECT_ACCESS,CREATE_DRAFT`. Les contrôles de projet et de permission côté backend restent actifs.

Dans ce mode, le filtre du jeton administrateur est ignoré uniquement pour les POST de création de preview et de DRAFT. Les autres mutations gardent le contrôle du jeton configuré. Le port AI publié sur l'hôte est lié à `127.0.0.1:8082` ; les conteneurs Compose communiquent entre eux sur leur réseau Docker.

Ce réglage est destiné à un environnement local de confiance pour le développement et les tests manuels. Ne l'exposez pas à des utilisateurs non fiables, ne l'activez pas en recette, staging ou production, et ne considérez pas l'acteur simulé comme une authentification réelle. Le mock est désactivé par défaut hors de cette configuration locale.

Démarrer l'environnement avec `docker compose up --build`. Ouvrir `http://localhost:4300`, sélectionner le projet local, aller à Preview IA, générer une preview assemblée puis choisir explicitement « Créer le brouillon ». Le scénario est ensuite consultable dans la bibliothèque. Les contrôles V4 existants restent requis pour obtenir une preview admissible.

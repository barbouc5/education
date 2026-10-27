# Préparation locale du catalogue Robot pour l’E2E

## Cause du refus V4

`CertifiedCatalogEligibilityService` cherche d’abord une attestation pour le projet **et** la version courante. Si elle n’existe pas mais qu’une autre attestation du projet existe, il retourne `CATALOG_CERTIFICATION_VERSION_MISMATCH`. Une version de configuration 11 avec ce statut signifie donc qu’une certification existe pour une autre version, sans attestation V4 correspondante à la version 11. Le statut ne signifie pas que les quatre mots-clés ou la validation logique sont invalides.

La validation logique liste toujours `RESOURCE_PHYSICAL_EXISTENCE`, `RESOURCE_CONTENT_SHA256` et `RESOURCE_TRANSITIVE_IMPORTS` comme contrôles hors de son périmètre. Le Runner réalise ces contrôles séparément : il monte le volume de ressources en lecture seule, vérifie les chemins, les fichiers, les imports et les mots-clés, calcule les SHA-256, puis signe l’attestation avec la clé Runner. Le backend vérifie cette attestation avant de promouvoir les SHA-256 et les dates de preuve dans le catalogue. Ces contrôles V4 restent obligatoires.

## Action locale

Le bouton « Préparer le catalogue local » est proposé uniquement pour le projet de démonstration `00000000-0000-0000-0000-000000000001`. Il est activé par `EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED=true` avec le profil Spring `local` dans Docker Compose. La route `POST /api/test-projects/{projectId}/robot-catalog/prepare-local` n’est créée qu’en profil `local` avec cette propriété activée.

L’action procède ainsi :

1. Elle lit et valide la configuration logique courante. Une erreur logique bloque le processus avant toute certification.
2. Elle tente le contrôle d’éligibilité V4 complet. Si le catalogue est déjà admissible, elle retourne « déjà prêt » sans écriture, nouvelle attestation ni actualisation de date.
3. Si une préparation est nécessaire, elle enregistre la validation logique courante lorsqu’elle manque, demande une attestation au Robot Runner, puis promeut uniquement les preuves signées vérifiées.
4. Elle active le catalogue si nécessaire et exige que le contrôle d’éligibilité normal passe ensuite.

Les validations et activations réutilisées ne changent pas `configurationVersion`. L’action ne modifie aucun mot-clé, ressource, fichier, volume ou secret. Si le Runner refuse un fichier ou un import, le compte rendu affiche le code et les diagnostics retournés par le vérificateur.

Cette route locale peut demander au Runner de lancer son vérificateur Docker éphémère en lecture seule sur le volume de ressources. Elle ne lance aucun scénario Robot. Le port API reste lié à la boucle locale de l’hôte ; cette fonction n’est pas destinée à un réseau partagé ou à des utilisateurs non fiables. Les mécanismes d’authentification et permissions de production ne sont pas remplacés par ce raccourci local.

## Parcours de test manuel

Avec les variables Compose et les clés Runner déjà configurées :

```bash
docker compose up --build -d
docker compose ps
```

Puis :

1. Ouvrir `http://localhost:4300`, choisir le projet de démonstration et consulter **Catalogue Robot**.
2. Cliquer **Préparer le catalogue local**. Vérifier les étapes de validation, certification, preuve physique et activation, ainsi que le SHA-256 et l’horodatage retournés par le serveur.
3. Ouvrir **Preview IA**, saisir un besoin et générer une preview. Ollama est appelé réellement selon `OLLAMA_API_URL` et `OLLAMA_MODEL` du service Compose ; aucune étape de secours ne remplace sa réponse.
4. Créer explicitement le DRAFT depuis une preview assemblée.
5. Depuis la version, effectuer les actions D4 : validation métier explicite puis préparation de source Robot.
6. Effectuer la publication V11 explicitement, puis lancer l’exécution vérifiée D6 dans un environnement choisi.
7. Consulter l’exécution et ses rapports dans l’interface.

Une certification Runner est limitée par son TTL configuré. Si elle expire avant la preview, relancer la préparation locale renouvelle les preuves par le Runner. Ne pas utiliser `docker compose down -v` : les volumes du projet contiennent les données de développement.

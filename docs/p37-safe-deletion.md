# Suppression sûre — inventaire et décisions

## Analyse préalable (avant implémentation)

Le modèle de conception de tests utilise Spring JDBC, pas des entités JPA.
Les entités JPA de l'application de démonstration sont dans un autre module et ne
sont pas des projets/scénarios EduPilot Test. Aucune table de campagnes n'existe
dans les migrations test-platform V1–V15 ; le menu Campagnes est indisponible.

| Élément | Dépendances et protection | Suppression / alternative |
| --- | --- | --- |
| Projet | Environnements V1 ; catalogue V2/V3 ; attestations V4 ; scénarios V5 ; previews/provenance V9 ; audits V10 ; publication V11 ; filiation V15 | Physique uniquement sans scénario, preview, certification, validation/activation ; nettoyer seulement environnements inutilisés et configuration locale non protégée. Sinon désactivation existante. |
| Scénario | Versions, statut ACTIVE/ARCHIVED ; références composites projet/scénario | Supprimer ses seuls DRAFT historiques sans preuves ni exécution ; sinon conserver. Archivage existant à examiner sans inventer de cycle de vie. |
| Version | Statut PUBLISHED ; exécutions/rapports ; preview consommée, provenance, validations, préparation, publication, filiation | Un DRAFT sans ces références est supprimable ; D6 avec provenance conservé même sans publication pour préserver la consommation et l'idempotence. Aucun numéro existant renuméroté ou réutilisé. |
| Mot-clé | Arguments/valeurs autorisées (cascades SQL existantes), ressource associée, profil setup/teardown, plans et preuves JSON | Suppression physique seulement dans configuration non validée/active/certifiée et sans scénario/preview ; sinon désactivation existante (le DELETE actuel reste logique). |
| Argument | Contrat du mot-clé et valeurs autorisées, position des arguments | Même garde que le mot-clé ; supprimer un argument terminal seulement pour ne pas déplacer silencieusement les autres positions. Les modifications plus complexes restent dans l'éditeur existant. |
| Ressource globale | Associations de plusieurs projets, SHA/physique, attestations et snapshots JSON ; aucune propriété projet | Suppression physique suspendue : pas d'appartenance autorisable au projet. Dissociation existante si ses dépendances le permettent. Aucun fichier physique supprimé. |
| Configuration catalogue | Profil, associations, mots-clés/arguments, configuration_version ; validation/activation et attestations | Réinitialisation physique du graphe local seulement non protégé ; ressources globales et compteur de configuration conservés. Catalogue certifié/actif interdit. |
| Preuves, audits, publications, exécutions, rapports | FK RESTRICT et triggers immuables V10/V11/V15, suites et rapports sur filesystem | Jamais supprimés par cette fonctionnalité. |

La présence de preuves JSON sans FK vers chaque keyword impose une garde
conservative au niveau du projet pour les suppressions du catalogue.
Une suppression ne doit pas extraire une preuve de sa chaîne D6 ni oublier une
attestation expirée : la péremption n'autorise pas sa suppression.

Ordre de verrouillage envisagé : projet, scénario, versions triées ; pour le
catalogue, projet puis ses éléments. Aucune suppression des ressources globales,
donc aucune acquisition inversée des verrous des autres projets.

Le compteur MAX(version_number)+1 réutiliserait le numéro d'un dernier DRAFT
supprimé : une migration additive est nécessaire pour conserver un compteur
maximal par scénario. Elle ne modifie ni les versions, ni les preuves.

Les nouvelles suppressions devront cumuler le filtre administratif existant et
PROJECT_ACCESS ; aucune permission locale ajoutée automatiquement.

## Implémentation retenue

### Dépendances examinées

- `project/repository/TestProjectRepository`, `TestEnvironmentRepository`, contrôleurs
  `TestProjectController` et services projet : gestion administrative et contexte.
- `robot/scenario/persistence/RobotScenarioPersistenceRepository`,
  `RobotScenarioManagementService`, contrôleur de gestion : identité, DRAFT,
  publication historique et archivage existant.
- `robot/preview` : consommation transactionnelle, provenance, validation sémantique,
  vérificateur déterministe, filiation ; `robot/scenario/preparation` et
  `robot/scenario/publication` : preuves immuables et publication durable.
- `robot/scenario/execution` : admission et historique ; FK exécution → version et
  environnement, rapport → exécution ; références de replay V8 conservées.
- `robot/catalog/admin/repository` et services administratifs, `catalog/project`,
  `catalog/certification` : graphe local, registre global et attestations.
- Les bindings/références de keywords dans les plans et snapshots sont aussi en
  JSON ; il n'existe pas de table de bindings autonome à supprimer dans ce modèle.
  Les connaissances Robot ne sont pas un second catalogue administrable via ces
  routes : aucune action de suppression artificielle n'y est ajoutée.
- Les contraintes RESTRICT restent en place. Les seules cascades utilisées sont
  celles déjà définies pour keyword → argument → valeur autorisée dans V2.
  Aucune cascade nouvelle, aucun accès au filesystem pour effacer suites ou logs.

### API additives

Préfixe commun : `/api/test-projects/{projectId}`.

| Méthode et suffixe | Objet |
| --- | --- |
| GET `/deletion-options?type=PROJECT|SCENARIO|VERSION|KEYWORD|ARGUMENT|CATALOG&parentId=...&itemId=...` | Vérification différée des dépendances, nom exact, jeton de confirmation, motifs de refus |
| DELETE (préfixe seul) | Projet vide de données protégées, nettoyage explicite des configurations inutilisées |
| DELETE `/scenarios/{scenarioId}` | Scénario et ses seuls DRAFT jetables |
| DELETE `/scenarios/{scenarioId}/versions/{versionId}` | DRAFT individuel sans preuve ni référence protégée |
| DELETE `/robot-catalog/keywords/{keywordId}/permanent` | Mot-clé physique, distinct du DELETE historique qui désactive |
| DELETE `/robot-catalog/keywords/{keywordId}/arguments/{argumentId}` | Dernier argument d'un keyword modifiable |
| DELETE `/robot-catalog/configuration` | Graphe local non protégé ; ni ressource globale ni certification |

`parentId` désigne le scénario pour VERSION et le keyword pour ARGUMENT ;
`itemId` désigne l'élément sauf PROJECT/CATALOG. La réponse options contient
`name`, `token`, `allowed`, `blockers`. Le corps DELETE contient
`confirmationName` et `expectedToken`. Le jeton compare l'état observé ; il
n'est pas une autorisation. Les dépendances sont relues sous verrous au DELETE.
Les écritures de catalogue existantes sérialisent sur le projet et avancent son
compteur de configuration, inclus dans cette comparaison.

Le filtre administratif existant protège tous les DELETE ; le service exige
également l'identité courante et PROJECT_ACCESS. Les lectures options exigent
PROJECT_ACCESS. Aucune permission, aucun rôle ni allowlist P3.7 n'est modifié.
204 après commit ; 400 confirmation invalide ; 401 jeton administratif invalide ;
403 accès projet refusé ; 404 cible absente du périmètre ; 409 dépendance,
confirmation obsolète ou conflit SQL avec rollback. Le mode administratif
non configuré conserve son 503 existant. Les logs de succès indiquent acteur,
projet, type et identifiant après commit, sans secret ; aucune nouvelle politique
ou table de rétention d'audit n'est inventée.

### Transactions et concurrence

Verrous projet → scénario → versions triées par UUID pour la suppression ;
projet → keyword → argument pour le catalogue. Aucune ressource globale ni autre
projet n'est verrouillé par le nettoyage. Les parcours D6 existants prennent déjà
le projet avant les preuves/scénarios ; le parcours historique d'allocation prend
le scénario, puis ses versions, sans attendre ensuite le projet. Les FK et le
verrou version protègent également les insertions d'exécution/publication.
Toute dépendance SQL inattendue fait échouer la transaction entière.

La publication historique peut écrire un artefact avant son UPDATE de version :
si la suppression a gagné, sa finalisation échoue et peut laisser un artefact
orphelin, comme le prévoit déjà ce parcours. Aucun fichier n'est supprimé ni
aucune publication annoncée réussie par ce nettoyage.

### Migration V16

`V16__retain_scenario_version_numbers.sql` ajoute `last_version_number` à
l'identité du scénario et l'initialise avec le maximum existant. Un trigger
BEFORE INSERT conserve ce maximum pour les insertions de versions. L'allocation
normale incrémente désormais ce compteur sous le verrou du scénario, au lieu de
recalculer MAX+1. Les versions, numéros existants, audits et preuves ne sont pas
réécrits. La suppression du dernier DRAFT laisse un trou volontaire ; son numéro
n'est pas réutilisé par les parcours applicatifs. Compteur et nouvelle version
participent à la même transaction. Backend et migration doivent être livrés
ensemble lors d'un déploiement ultérieurement autorisé.

### Angular

Un seul composant partagé `DeleteActionComponent` : contrôle différé des
options, dialogue natif modal, nom exact, motifs de blocage, annulation, focus,
verrou de double soumission et toast commun après réponse serveur uniquement.
Le dialogue annule ses souscriptions quand sa cible change ou à sa destruction.
Après erreur, une nouvelle inspection est nécessaire avant confirmation.
Les actions sont dans les détails secondaires ; aucune action de suppression
individuelle n'est affichée pour une version publiée.

Après suppression confirmée, les listes sont relues et les filtres conservés.
Le contexte de travail n'est effacé que si le projet supprimé était sélectionné.
Le catalogue ferme son détail et conserve les filtres du même projet. Les
scénarios nettoient uniquement la sélection concernée et les paramètres URL
scénario/version devenus invalides.

### Fichiers de cette intervention

Backend, sous `EduPilot-ai/src/main` :

- `java/com/scholarmba/ai/cleanup/DeletionService.java`
- `java/com/scholarmba/ai/cleanup/DeletionController.java`
- `java/com/scholarmba/ai/cleanup/DeletionBlockedException.java`
- `java/com/scholarmba/ai/cleanup/DeletionExceptionHandler.java`
- `java/com/scholarmba/ai/robot/scenario/persistence/RobotScenarioPersistenceRepository.java`
- `resources/db/test-platform/V16__retain_scenario_version_numbers.sql`

Tests backend, sous `EduPilot-ai/src/test/java/com/scholarmba/ai/cleanup` :

- `DeletionControllerTest.java`
- `DeletionPostgresIntegrationTest.java`

Frontend, sous `EduPilot-test-web/src/app` :

- `shared/ui/deletion.service.ts`
- `shared/ui/delete-action.component.ts`
- `shared/ui/ui.spec-runner.ts`
- `features/projects/projects.component.ts`
- `features/scenarios/scenario-workflow-card.component.ts`
- `features/scenarios/scenario-workflow-center.component.ts`
- `features/robot-catalog/robot-catalog.component.ts`

Documentation : `docs/p37-safe-deletion.md`. Les autres modifications déjà
présentes dans le workspace ne font pas partie de cette intervention.

## Cas complexes suspendus et alternatives

- **Ressources globales** : suppression physique non exposée. Il faut d'abord
  définir une autorisation globale/propriété et analyser toutes les références
  inter-projets et fichiers. La dissociation administrative existante reste
  disponible selon ses propres contrôles ; elle ne supprime pas le registre.
- **Versions de catalogue** : V4 est un mécanisme de certification, les numéros
  V4/V5 de configuration sont des compteurs/snapshots, pas des lignes de catalogue
  historisées indépendamment supprimables. Seule la configuration locale non
  protégée est nettoyable ; attestations et snapshots restent conservés.
- **Archivage** : l'état ARCHIVED et son API existent. Leur création de nouvelles
  versions est refusée ; l'exécution historique n'applique pas uniformément ce
  contrôle. Ne pas promettre qu'un nouvel archivage empêche toute exécution sans
  revue séparée de ces admissions. Aucun nouveau cycle de vie ni nouvelle action
  d'archivage n'est introduit ici. La désactivation projet/catalogue reste une
  opération distincte, avec les limites de ses règles existantes.
- **DRAFT D6** : provenance/consommation/filiation sont conservées, même sans
  validation métier. Leur suppression demanderait une politique explicite de
  conservation et une évolution de l'idempotence, hors de ce nettoyage.
- **Conservatisme catalogue** : même un keyword apparemment inutilisé est bloqué
  dès qu'un scénario ou preview existe dans le projet, car les références JSON
  ne permettent pas de prouver exhaustivement l'absence d'usage individuel.
- **Arguments** : retrait terminal uniquement ; les modifications/repositionnements
  plus complexes restent soumis à l'éditeur et à sa validation existante.

## Validation isolée effectuée

Exécution depuis une copie Linux de chaque module sous
`/tmp/edupilot-deletion-check`, avec les sources du workspace synchronisées et
les dépendances Node Linux existantes. Aucun node_modules Windows remplacé.
Java 21 via `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`, Maven 3.9.11.

| Vérification finale | Réussis | Échoués | Ignorés |
| --- | ---: | ---: | ---: |
| `npm run test:ui` | 104 | 0 | 0 |
| `npm run test:workbench` | 105 | 0 | 1 |
| Backend régression ciblée (15 classes) | 205 | 0 | 0 |
| Backend création/logical workflow (2 classes supplémentaires) | 44 | 0 | 0 |
| **Total sans compter les relances intermédiaires** | **458** | **0** | **1** |

Le test Workbench ignoré préexistait : « Workflow Center garde l’IA par défaut
et permet le mode déterministe sans mutation automatique » (sélecteur de projet
vide). Workbench détail : D2 70 réussis/1 ignoré, conception déterministe 13 et
catalogue 22. UI ajoute 17 cas de suppression aux 87 cas existants.

Les 205 tests backend incluent les 47 nouveaux : contrôleur 18, PostgreSQL 29.
La migration V15 → V16 est appliquée à des fixtures historiques dans le scratch,
avec comparaison des versions avant/après. Les tests vérifient refus des preuves,
certifications expirées, chaîne D6/V11 intacte, exécutions/rapports conservés,
appartenance projet/scénario, confirmations et permission, rollback d'un nettoyage
interrompu par une FK, deux suppressions concurrentes, création de version et
publication concurrentes, allocation sans réutilisation et rollback du compteur.
Les publications de fixtures sont seulement des écritures SQL dans ce scratch :
aucun service de publication ni Robot Runner n'est appelé.

Commandes backend exécutées, depuis la copie de `EduPilot-ai` :

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=DeletionControllerTest,DeletionPostgresIntegrationTest,TestProjectControllerTest,TestProjectServiceTest,AdminMutationFilterTest,ProjectAccessGuardTest,ProjectRobotCatalogAdminServiceTest,ProjectRobotCatalogAdminReadServiceTest,CertifiedCatalogEligibilityServiceTest,RobotScenarioManagementServiceTest,DeterministicDraftVersionCreationServiceTest,DeterministicDraftVersionControllerTest,DeterministicDraftScenarioCreationServiceTest,ScenarioPreparationServiceTest,ScenarioPublicationServiceTest,ScenarioExecutionAdmissionServiceTest -Dedupilot.deletion.scratch-port=55479 test
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 /tmp/apache-maven-3.9.11/bin/mvn -B -Dtest=DraftScenarioCreationServiceTest,LogicalDesignWorkflowTest test
```

La sélection du premier lancement contient aussi le motif de classe
`DeterministicDraftScenarioCreationServiceTest`, absent du dépôt ; il n'ajoute
aucun test aux 15 classes réellement exécutées. Le deuxième lancement couvre
explicitement la création existante et son workflow logique avec les classes
présentes. Les nombres ci-dessus proviennent des rapports Surefire.

Le test PostgreSQL exige explicitement `edupilot.deletion.scratch-port=55479`
et utilise le rôle de test `deletion_test`. Un cluster natif temporaire séparé
et des bases générées pour chaque lancement ont été utilisés ; aucune connexion
à PostgreSQL P3.7, aucun conteneur. Ne pas activer cette propriété sur un serveur
applicatif. Les autres tests de régression utilisent des mocks isolés.

`npm run build` : réussi ; cinq avertissements préexistants de fichiers
TypeScript inutilisés. Aucun nouvel avertissement de compilation.

`git diff --check -- EduPilot-test-web` : réussi, code 0.
Contrôle ciblé backend/documentation de cette intervention : réussi, code 0.
Les nouveaux fichiers non suivis ont aussi été contrôlés séparément, sans
espacement final. Le contrôle global `git diff --check` signale une ligne vide
préexistante à la fin de `docker-compose.p37.e2e.yml:100`, laissée intacte.

## Validation manuelle ultérieure dans P3.7

Aucun déploiement, aucune exécution Robot, aucune modification des données P3.7
ni des autorisations n'ont été effectués par cette intervention.

Après validation du changement et déploiement effectué par l'équipe :

1. Vérifier la migration V16 au démarrage avant d'utiliser les nouvelles API.
2. Utiliser uniquement un projet et des données de démonstration jetables créés
   expressément pour cette validation, avec une identité déjà habilitée au projet
   et un jeton administratif existant. Ne pas changer les droits pour faciliter
   le test ; un 403 reste un refus attendu si le projet n'est pas autorisé.
3. Vérifier au clavier le dialogue : ouverture, focus initial sur Annuler,
   tabulation, Escape, nom exact, bouton désactivé pendant l'envoi ; annuler une
   première fois et vérifier que rien ne disparaît.
4. Sur ce fixture seulement, supprimer un élément autorisé, vérifier réponse 204,
   toast après réponse, compteurs actualisés et filtres conservés. Si c'est le
   projet de travail, vérifier le nettoyage du contexte ; sinon préserver le
   projet courant. Ne jamais supprimer le projet historique EduPilot.
5. Sur des éléments protégés, consulter seulement les options de suppression :
   motifs explicites, aucune confirmation disponible ; ne pas lancer de DELETE
   sur les données historiques de P3.7.
6. Vérifier cartes et dialogue en desktop/mobile, défilement du dialogue long,
   absence de débordement, contraste, lecteur d'écran et retour de focus. JSDOM
   ne valide pas le rendu réel ni le confinement de focus natif du navigateur.
7. Vérifier Scénarios et Historique V1/V2 en lecture seule après navigation ;
   aucune publication ni exécution requise pour cette validation UI.

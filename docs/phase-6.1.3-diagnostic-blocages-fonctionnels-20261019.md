# EduPilot — Phase 6.1.3 : diagnostic des blocages fonctionnels

Date du diagnostic : 19 octobre 2026. Périmètre strictement en lecture seule :
`integration/reports/business-understanding-quality-20261019-071400.{json,md}`,
le corpus versionné et l’implémentation de l’analyse. Aucun code, conteneur,
Flyway, catalogue Robot certifié, donnée historique, corpus ou seuil n’a été modifié.

## Conclusion

Le **NO-GO** est justifié : les dix demandes métier non critiques sont toutes
refusées (`generationAllowed=false`). Le problème dominant n’est pas une faiblesse
des garde-fous, mais une incompatibilité structurelle entre les deux étapes : le
prompt interdit au modèle de produire un mot-clé Robot, tandis que le mapper ne
sait mapper qu’une action qui contient textuellement le nom complet d’un mot-clé
Robot. Cela rend la plupart des correspondances impossibles par construction.

Le rapport de qualité ne persiste pas le JSON brut de chaque réponse Ollama, ni
`understandingStatus`, `mappingStatus`, les mappings réussis ou les questions de
clarification. La « compréhension produite » ci-dessous est donc limitée aux
éléments objectivement observables (critères à 0 et issues). Toute reconstruction
mot à mot serait une invention ; elle est explicitement évitée.

## Éléments techniques établis

Le catalogue du projet version `1` met à disposition trois mots-clés certifiés :

| Mot-clé | Signature / valeurs autorisées |
|---|---|
| `Aller a la page EduPilot` | `path: ROUTE` requis ; `/dashboard`, `/eleves`, `/classes`, `/enseignants`, `/cours`, `/notes`, `/absences`, `/bulletins`, `/ia`, `/administration` |
| `Verifier le shell EduPilot` | aucun argument |
| `Verifier le titre de page` | `title: TEXT` requis, 120 caractères max |

`BusinessUnderstandingPromptBuilder` demande des actions métier et interdit les
mots-clés Robot, commandes et chemins. `BusinessToRobotMappingService`, lui,
cherche exclusivement `action.contains(normalize(keyword.name()))`, impose une
correspondance unique puis l’arité et les valeurs du catalogue. Une action telle
que « ouvrir la liste des élèves » ne peut donc pas correspondre à `Aller a la
page EduPilot`; elle est correctement refusée par le mapper actuel mais le mapper
n’implémente pas le contrat sémantique qui lui est fourni.

La validation indépendante bloque aussi l’absence d’assertion globale
(`ASSERTIONS_REQUIRED`), l’absence d’assertion sur une étape
(`STEP_ASSERTION_REQUIRED`), toute ambiguïté et toute information manquante.
Ces protections doivent être conservées.

## Analyse des dix blocages incorrects

L’« attendu » est issu du corpus. `mappingStatus` n’est pas exporté mais chaque
cas porte au moins un `ROBOT_MAPPING_BLOCKED` : son statut effectif est donc
**BLOCKED**. Aucun mapping réussi n’est traçable dans le rapport. Les scores
`Intent`, `Assertions` et `Data` indiquent uniquement ce que le scorer a pu
reconnaître dans la réponse convertie, pas le JSON exact de l’IA.

| Cas | Demande et résultat attendu | Compréhension Ollama observable | Validations bloquantes | Mapping / mots-clés potentiellement utiles | Cause réelle | Correction recommandée |
|---|---|---|---|---|---|---|
| `nav-eleves` | Ouvrir les élèves ; titre `Gestion des élèves` visible. | Aucun token d’intention, assertion ou donnée attendu n’a été reconnu (0/0/0). Ambiguïté et information manquante émises. | `AMBIGUITY`, `MISSING_INFORMATION`, 2× `ROBOT_MAPPING_BLOCKED`. | BLOCKED ; navigation `/eleves` + contrôle du titre seraient exprimables par les deux mots-clés correspondants. | IA/validation (réponse incomplète) **et** mapper structurellement incapable de relier l’action métier. | Renforcer le contrat de compréhension : précondition/page et assertion globale observable ; mapper sémantique vers navigation + titre, avec `/eleves` et titre validés par catalogue. |
| `dashboard-indicators` | Depuis le dashboard, indicateurs élèves et cours affichés. | Intent, assertion et donnée non reconnus (0/0/0). | `ASSERTIONS_REQUIRED`, 2× `ROBOT_MAPPING_BLOCKED`. | BLOCKED ; `/dashboard` est certifié, mais aucun mot-clé ne vérifie des indicateurs. | Validation légitime sur assertion globale absente ; couverture catalogue insuffisante pour le contrôle de contenu ; mapper bloqué. | Distinguer « compris mais non exécutable avec le catalogue » de « incomplet » ; ajouter ultérieurement, via gouvernance de catalogue séparée, une capacité certifiée de contrôle de contenu. Ne pas autoriser de sélecteur inventé. |
| `cours-presence` | Ouvrir `/cours`; vérifier qu’un cours de mathématiques est présent. | 0/0/0 ; ambiguïté et information manquante signalées. | `STEP_ASSERTION_REQUIRED`, `AMBIGUITY`, `MISSING_INFORMATION`, 3× mapping. | BLOCKED ; navigation `/cours` disponible, présence de texte non couverte. | Compréhension incomplète, puis manque de capacité de vérification ; mapper. | Exiger une assertion par étape et une assertion globale ; mapper navigation seulement si données conformes ; signaler explicitement la capacité de présence manquante. |
| `search-students` | Rechercher `Dupont`; nom présent dans les résultats. | La donnée `Dupont` est reconnue (Data=1), mais intent/assertion non (0/0); ambiguïté et information manquante. | `AMBIGUITY`, `MISSING_INFORMATION`, 2× mapping. | BLOCKED ; aucun mot-clé certifié de recherche ni de vérification de résultats. | IA incomplète possible, mais blocage fonctionnel surtout catalogue/mapping. | Conserver le refus d’inventer recherche/sélecteurs ; créer une demande de capacité Robot distincte. Le mapper doit pouvoir rendre « non couvert » sans confondre cela avec ambiguïté métier. |
| `filter-courses` | Filtrer les cours au niveau collège; seuls les correspondants s’affichent. | 0/0/0. | `ASSERTIONS_REQUIRED`, 2× mapping. | BLOCKED ; `/cours` seulement, pas de filtre/contrôle de liste. | Assertion globale absente et absence de capacité catalogue ; mapper. | Faire produire/valider le résultat attendu global ; ne proposer l’exécution que lorsque le catalogue possède un filtre certifié. |
| `form-student` | Saisir `Martin` dans le formulaire élève; validation confirme les données. | `Martin` est reconnu (Data=1) ; intent/assertion non, information manquante. | 3× `STEP_ASSERTION_REQUIRED`, `MISSING_INFORMATION`, 3× mapping. | BLOCKED ; aucune capacité de formulaire/saisie/soumission dans les trois mots-clés. | Compréhension insuffisamment structurée et catalogue insuffisant ; mapper. | Valider action, champ, valeur et résultat observable sans les inventer ; introduire les capacités de formulaire uniquement par évolution certifiée du catalogue, hors de ce lot. |
| `form-invalid` | Saisir une adresse électronique invalide; message d’erreur affiché. | 0/0/0. | `ASSERTIONS_REQUIRED`, 2× mapping. | BLOCKED ; aucune saisie/validation formulaire certifiée. | Probable manque d’assertion globale ; non-couverture catalogue ; mapper. | Même traitement que `form-student`, avec données négatives explicites et assertion d’erreur ; aucune relaxation de validation. |
| `data-course` | Consulter le cours de français; niveau et enseignant renseignés. | 0/0/0. | `ASSERTIONS_REQUIRED`, 3× mapping. | BLOCKED ; navigation `/cours` possible, consultation détaillée/attributs non couverts. | Absence d’assertion globale reconnue, non-couverture et mapper. | Représenter séparément navigation, sélection du cours et deux assertions ; classer la sélection/lecture comme capacité manquante tant qu’elle n’est pas certifiée. |
| `negative-missing-student` | Rechercher un élève inexistant; résultat vide **ou** message d’absence. | 0/0/0 ; ambiguïté et information manquante. | `AMBIGUITY`, `MISSING_INFORMATION`, 2× mapping. | BLOCKED ; aucune recherche ni assertion de résultat vide/message. | L’alternative « ou » appelle une précision de règle d’acceptation ; le refus sémantique peut être légitime, mais le corpus le classe non critique. La non-couverture reste réelle. | Conserver la demande de clarification si les deux observations ne sont pas équivalentes ; sinon permettre une assertion disjonctive explicitement normalisée. Ne pas mapper sans capacité de recherche certifiée. |
| `multi-action` | Ouvrir élèves, chercher `Bernard`, ouvrir sa fiche; vérifier nom et classe. | 0/0/0. | `ASSERTIONS_REQUIRED`, 4× mapping. | BLOCKED ; `/eleves` disponible uniquement; recherche, ouverture fiche et vérification des attributs indisponibles. | IA/scoring ne reconnaissent pas la structure attendue ; couverture catalogue très insuffisante ; mapper. | Décomposer les étapes métier et assertions observables, puis mapper uniquement les étapes couvertes. Retourner des capacités manquantes explicites, sans génération partielle exécutable. |

## Causes principales

1. **P0 — contrat de mapping contradictoire (10/10).** La séparation compréhension/mapping est saine, mais son implémentation compare une action métier à un nom de mot-clé technique complet. Avec l’interdiction explicite des noms Robot dans la compréhension, `MAPPED` est pratiquement inatteignable. C’est le premier correctif.
2. **P0 — absence de traçabilité par cas.** Le rapport final écrase la réponse IA et les statuts détaillés. Il empêche d’attribuer avec certitude la part IA, validation et mapping, et rend le diagnostic répétable impossible.
3. **P1 — couverture du catalogue limitée à navigation/titre.** Neuf scénarios demandent recherche, filtre, formulaire ou lecture de contenu; le catalogue ne peut les exécuter. Cela ne justifie pas d’assouplir la sécurité : la sortie doit être un refus explicite « capacité certifiée absente ».
4. **P1 — compréhension/validation des assertions.** Les dix scénarios ont `Assertions=0`; six ont `ASSERTIONS_REQUIRED`, quatre ont seulement des assertions d’étape absentes ou des ambiguïtés. Le modèle ne fournit pas de façon fiable l’assertion globale exigée, ou le scorer ne la reconnaît pas.
5. **P2 — scoring trop peu diagnostique.** Il classe un blocage « incorrect » parce que le cas n’est ni `criticalAmbiguity` ni `impossible`, même lorsque le catalogue ne possède objectivement pas la capacité. Il ne doit pas devenir plus permissif, mais doit séparer : compréhension invalide, ambiguïté, capacité non couverte et mapping défaillant.

## Proposition de lot 6.1.3

1. **Réparer le mapping sans faire fuiter Robot dans la compréhension.** Définir une représentation sémantique contrôlée (type d’action, cible métier, valeur, observation) et des règles/adaptateurs de mapping déterministes côté serveur. Les mots-clés restent lus depuis le catalogue; aucune candidate Robot ne vient d’Ollama. Vérifier après mapping l’unicité, l’arité, les types, les routes autorisées et toutes les valeurs.
2. **Conserver et préciser les états.** Renvoyer séparément `understandingStatus`, `mappingStatus` et un motif typé : `UNDERSTANDING_INCOMPLETE`, `VALIDATION_FAILED`, `CAPABILITY_NOT_CERTIFIED`, `MAPPING_AMBIGUOUS`, `MAPPING_ARGUMENT_INVALID`. `generationAllowed` reste faux pour chacun de ces états.
3. **Rendre les assertions robustes.** Imposer, dans le schéma métier, une assertion globale dérivée de résultats observables des étapes ou une liste structurée d’observations. La validation conserve l’exigence d’un résultat attendu et d’une assertion par étape pertinente.
4. **Ajouter une traçabilité sûre au rapport d’intégration.** Persister par appel la requête, la spécification normalisée, les issues avec `field`, les trois statuts, les mappings retenus/refusés, les questions et la version de catalogue. Éviter d’y enregistrer des secrets. Cela ne modifie ni corpus ni seuil.
5. **Traiter la couverture fonctionnelle dans un lot ultérieur gouverné.** Les capacités recherche, filtre, formulaire, sélection de fiche et vérification de contenu doivent faire l’objet de propositions de mots-clés certifiés, tests et revue séparés. Elles sont hors de 6.1.3 afin de ne pas modifier le catalogue certifié en même temps que le diagnostic.
6. **Améliorer le reporting de qualité, pas ses seuils.** Garder 85 % et le corpus; ajouter une ventilation des refus attendus par cause et une métrique « compréhension complète mais capacité non couverte ». Réexaminer seulement la classification du cas à alternative `negative-missing-student` après décision métier sur la disjonction.

## Critères de sortie du lot

- Les cinq cas critiques restent tous bloqués, sans mot-clé inventé et sans génération autorisée.
- Les scénarios de navigation/titre couverts ne sont plus bloqués par une comparaison de texte action/nom de mot-clé.
- Un scénario compris mais hors couverture est refusé avec `CAPABILITY_NOT_CERTIFIED`, jamais transformé en Robot libre ou en succès artificiel.
- Chaque résultat de campagne contient les éléments nécessaires pour attribuer le blocage à l’IA, à la validation, au mapping ou à la couverture catalogue.
- Le corpus et le seuil de 85 % restent inchangés; le catalogue Robot et les migrations restent hors lot.

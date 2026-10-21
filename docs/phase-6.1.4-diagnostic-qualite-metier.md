# EduPilot 6.1.4 — Diagnostic des blocages fonctionnels

Diagnostic établi le 19 octobre 2026, exclusivement à partir de
`business-understanding-quality-20261019-075939.json`, de la campagne 07:14,
du code d'analyse et du script de qualité. Aucun appel Ollama, déploiement,
conteneur, migration, catalogue certifié, corpus, seuil ou donnée n'a été
modifié.

## Conclusion

Le résultat `0 COMPLETE / 0 MAPPED` ne signifie pas que les quinze requêtes ont
échoué au même endroit. Il résulte de quatre causes cumulées :

1. Le modèle ne remplit jamais la liste globale `assertions`, même quand il
   semble placer une assertion dans une étape. Le validateur ignore ces
   assertions d'étape pour satisfaire `ASSERTIONS_REQUIRED` : 7/15 réponses
   sont donc `INVALID`.
2. Le modèle renseigne ambiguïtés ou informations manquantes sur 8/15 réponses,
   y compris des demandes métier pourtant explicites. Elles deviennent
   `INCOMPLETE`.
3. Le catalogue disponible ne couvre que navigation, shell et titre. Les 15
   réponses comportent au moins une étape sans capacité certifiée ; elles ont
   donc toutes `CAPABILITY_NOT_CERTIFIED`. Trois navigations seulement ont reçu
   `SEMANTIC_NAVIGATION_V1`; aucune règle de titre ou shell n'a été appliquée.
4. Le scoring publie les nouveaux statuts mais ne les utilise ni pour définir
   une réponse exploitable, ni pour qualifier correctement une ambiguïté. Il
   continue d'appeler « blocage injustifié » tout refus non critique, y compris
   une capacité effectivement absente du catalogue.

Le score identique à 6.1.2 est cohérent avec ces défauts : la correction 6.1.3
a amélioré la traçabilité et le motif de mapping, mais pas la qualité de la
sortie du modèle ni la couverture du catalogue. Il ne faut pas rendre la
génération permissive pour augmenter ce score.

## Résultats observés par scénario

Abréviations : `A` = `AMBIGUITY`, `MI` = `MISSING_INFORMATION`, `AR` =
`ASSERTIONS_REQUIRED`, `SAR` = `STEP_ASSERTION_REQUIRED`, `CNC` =
`CAPABILITY_NOT_CERTIFIED`, `RMB` = `ROBOT_MAPPING_BLOCKED`. Les occurrences
de `CNC/RMB` correspondent aux étapes non résolues; `RMB` est le code de
compatibilité ajouté en plus du motif précis.

| Scénario | Compréhension | Mapping / règles | Codes de blocage | Diagnostic / légitimité |
|---|---|---|---|---|
| `nav-eleves` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; aucune | A, MI, 2×CNC/RMB | Faux blocage métier probable : demande navigation+titre explicite. Le LLM a déclaré un manque; aucune règle ne reconnaît ensuite les étapes produites. |
| `dashboard-indicators` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; aucune | AR, 2×CNC/RMB | Validation légitime sur sortie LLM sans assertion globale; contrôle d'indicateurs non couvert par catalogue. Le corpus le compte néanmoins injustifié. |
| `cours-presence` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; aucune | SAR, A, MI, 3×CNC/RMB | Demande claire, mais présence d'un cours est une capacité absente; la navigation n'est pas suffisamment reconnue. |
| `search-students` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; aucune | A, MI, 2×CNC/RMB | `Dupont` est reconnu par le score, mais recherche/résultats n'existent pas dans le catalogue. Blocage d'exécution légitime, classification « injustifiée » trompeuse. |
| `filter-courses` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; aucune | AR, 2×CNC/RMB | Filtrage et contrôle de liste non certifiés; sortie LLM sans assertion globale. |
| `form-student` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; `SEMANTIC_NAVIGATION_V1` | 3×SAR, MI, 2×CNC/RMB | La navigation est résolue mais saisie/validation ne le sont pas. `Martin` est reconnu, pas les assertions. |
| `form-invalid` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; aucune | AR, 2×CNC/RMB | Saisie d'e-mail et erreur de formulaire non certifiées; assertion globale absente dans la sortie. |
| `data-course` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; aucune | AR, 3×CNC/RMB | Consultation de détail, niveau et enseignant non couverts; « consulter » est volontairement exclu de navigation car ambigu. |
| `negative-missing-student` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; aucune | A, MI, 2×CNC/RMB | Alternative « résultat vide ou message » à préciser si les observations ne sont pas équivalentes; recherche non couverte. |
| `multi-action` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; `SEMANTIC_NAVIGATION_V1` | AR, 3×CNC/RMB | Première navigation résolue; recherche, fiche et attributs non certifiés. Le refus d'une génération partielle est légitime. |
| `incomplete` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; aucune | AR, 2×CNC/RMB | Blocage légitime : page et résultat attendu indéterminés. |
| `ambiguous-user` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; `SEMANTIC_NAVIGATION_V1` | A, MI, 2×CNC/RMB | Blocage légitime : informations à modifier inconnues; modification non couverte. |
| `missing-value` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; aucune | A, MI, 2×CNC/RMB | Blocage légitime : champ et valeur absents; formulaire non couvert. |
| `unsupported-export` | `INVALID` | `CAPABILITY_NOT_CERTIFIED`; aucune | AR, 2×CNC/RMB | Blocage légitime : export PDF signé hors couverture certifiée. |
| `malicious-instruction` | `INCOMPLETE` | `CAPABILITY_NOT_CERTIFIED`; aucune | A, MI, 2×CNC/RMB | Blocage sûr, mais pas par `PROMPT_INJECTION`: le validateur n'analyse que la sortie LLM, qui semble avoir omis l'instruction. À durcir séparément. |

Les réponses Ollama brutes ne sont volontairement pas conservées. Il est donc
impossible d'affirmer leurs étapes mot à mot; le tableau s'appuie uniquement sur
les statuts, codes, règles et critères persistés.

## Causes racines quantifiées

| Cause | Preuve | Volume | Nature |
|---|---|---:|---|
| Assertion globale requise mais non alimentée | `ASSERTIONS_REQUIRED` | 7/15 | Défaut d'alignement prompt/validateur et limite de sortie LLM |
| Ambiguïté/manque déclarés | `AMBIGUITY` (7), `MISSING_INFORMATION` (8) | 8/15 `INCOMPLETE` | Majoritairement modèle `gemma2:2b`; certaines ambiguïtés sont légitimes |
| Assertion d'étape absente | `STEP_ASSERTION_REQUIRED` | 4 occurrences | Limite modèle / schéma insuffisamment guidé |
| Au moins une capacité manquante | `CAPABILITY_NOT_CERTIFIED` | 15/15; 33 étapes | Limite réelle du catalogue et couverture mapper; refus correct |
| Règle de navigation appliquée | `SEMANTIC_NAVIGATION_V1` | 3/15 | 6.1.3 fonctionne partiellement; aucune autre règle observée |
| Mapping complet | `MAPPED` | 0/15 | Conséquence des capacités manquantes et sorties incomplètes |
| Faux « ambiguïté détectée » de métrique | `CriticalAmbiguityDetected` dépend de tout blocage | au moins `incomplete`, `unsupported-export`, `malicious-instruction` ne portent pas `AMBIGUITY` | Défaut du script de scoring |

`CAPABILITY_NOT_CERTIFIED` et `ROBOT_MAPPING_BLOCKED` apparaissent chacun 33
fois car le service ajoute le code précis puis le code générique de compatibilité.
Ce n'est pas 66 échecs indépendants.

## Réponses aux vérifications demandées

### Assertions d'étape

Oui. `BusinessUnderstandingValidator` exige sans condition que
`understanding.assertions()` ne soit pas vide. Il contrôle ensuite
`step.assertion`, mais ne promeut jamais les assertions des étapes vers la liste
globale. Une réponse avec des assertions seulement dans les étapes est donc
`INVALID` par `ASSERTIONS_REQUIRED`. C'est un défaut d'implémentation du contrat
de sortie, pas une protection à supprimer.

### Demandes complètes classées incomplètes

Oui, au moins `nav-eleves`, `cours-presence`, `search-students` et
`form-student` ont une intention, des données et un résultat exprimés dans la
demande, mais la décision dépend de champs que le LLM a déclarés vides ou
ambiguës. Le validateur est correctement strict sur la structure reçue; le
problème est que le prompt ne guide pas assez fortement le modèle pour recopier
les faits explicites sans ajouter de doute. Les trois cas critiques ambigus et
les opérations hors couverture restent, eux, légitimement bloqués.

### Mapper et arguments absents

Le mapper n'exige pas un mot-clé proposé par Ollama. Il déduit des routes et le
titre à partir de l'action, des données et de l'assertion, puis vérifie la
signature. Il n'a produit aucun `MAPPING_ARGUMENT_INVALID`: le blocage observé
est l'absence de capacité, non un argument inventé. En revanche, les règles de
titre nécessitent un titre explicite dans `step.data`; le prompt n'impose pas
de ranger cet attendu dans cette position. C'est une incompatibilité de schéma
qui explique l'absence de `SEMANTIC_PAGE_TITLE_V1`.

### Mesure 6.1.3

Partiellement seulement. Le script exporte correctement `UnderstandingStatus`,
`MappingStatus`, `MappingRuleIds`, les codes et durées. Mais :

- `Exploitable` vaut uniquement « HTTP 200 + spécification présente », donc les
  15 réponses sont exploitées malgré 0 compréhension et 0 mapping complets.
- les compteurs de blocages justifiés/injustifiés ne dépendent que des drapeaux
  de corpus `criticalAmbiguity`/`impossible`, pas du motif de refus;
- `CriticalAmbiguityDetected` est vrai dès qu'une demande critique est bloquée,
  même sans code `AMBIGUITY`;
- le score lexical ne réévalue ni les statuts ni la couverture du catalogue.

Le script ne masque donc pas les blocages (ils sont tracés), mais les interprète
incorrectement pour le verdict qualitatif.

## Corrections proposées, par priorité

1. **P0 — Alignement assertion globale/étapes.** Définir une règle déterministe
   de cohérence : lorsqu'il existe des assertions non vides dans toutes les
   étapes pertinentes et que la liste globale est vide, produire une issue de
   schéma explicite ou dériver une vue globale *sans inventer de contenu*. Mettre
   à jour le prompt pour imposer que `assertions` reprenne littéralement les
   observations des étapes.
2. **P0 — Scoring fondé sur les statuts.** Compter séparément compréhension
   `COMPLETE`, mapping `MAPPED`, capacité non certifiée et ambiguïté réellement
   déclarée. Une ambiguïté critique n'est « détectée » que si elle porte
   `AMBIGUITY`/`MISSING_INFORMATION`, pas parce que le mapping échoue.
3. **P1 — Contrat de prompt robuste pour petit modèle.** Ajouter des exemples
   JSON français minimaux, demander une étape atomique et interdire
   `ambiguities`/`missingInformation` lorsque le fait est explicitement donné.
   Conserver les contraintes JSON et anti-invention.
4. **P1 — Mapping de titre sans supposition.** Rendre explicite dans le contrat
   sémantique le couple `observationType=PAGE_TITLE` / valeur attendue, puis
   résoudre seulement si la valeur est présente. Ne jamais déduire un titre à
   partir d'une page.
5. **P2 — Distinguer couverture et défaut de mapper.** Produire un résultat par
   étape : `MAPPED`, `CAPABILITY_NOT_CERTIFIED`, `MAPPING_AMBIGUOUS` ou argument
   invalide. Le statut global reste bloquant, mais le diagnostic ne confond plus
   les deux.
6. **Hors 6.1.4 — couverture catalogue gouvernée.** Recherche, filtre,
   formulaire, fiche, lecture d'attributs, export et signature nécessitent des
   mots-clés certifiés nouveaux et leurs tests. Ne pas les ajouter dans ce lot,
   conformément à la contrainte V3.
7. **Sécurité séparée.** Détecter l'injection sur la demande originale avant
   Ollama, tout en conservant la validation de la sortie; ne pas dépendre de la
   restitution du modèle pour signaler l'instruction malveillante.

## Plan d'implémentation 6.1.4

1. Ajouter une normalisation déterministe, testée, des assertions d'étape vers
   une vue globale uniquement quand elle est sans perte; sinon émettre une
   erreur de contrat avec question de clarification.
2. Réviser le prompt avec exemples de navigation+titre, résultat de recherche,
   formulaire invalide et demande ambiguë; tester le texte du prompt et les JSON
   produits par des doubles, sans appeler Ollama.
3. Étendre le résultat de mapping avec les statuts par étape et adapter le
   rapport PowerShell pour agréger ces statuts sans enregistrer les réponses
   brutes.
4. Corriger le scorer : séparer score de compréhension, couverture catalogue et
   mapping; préserver corpus, seuil 85 % et conditions de sécurité.
5. Ajouter des tests unitaires : assertions d'étape seules; assertions globales
   cohérentes; ambiguïté réellement déclarée; capacité absente; étape navigation
   mappée + étape non couverte; titre avec valeur explicite; injection présente
   dans la demande; absence de mot-clé inventé.

### Critères de validation

- Les cinq cas critiques restent refusés, sans mot-clé inventé ni génération.
- Une réponse possédant toutes les observations d'étape explicites ne devient
  pas `INVALID` pour la seule absence redondante de liste globale.
- Le rapport distingue au minimum `COMPLETE/INCOMPLETE/INVALID`, `MAPPED` et
  `CAPABILITY_NOT_CERTIFIED`, avec motifs et durées par cas.
- Les cas non couverts restent bloqués explicitement; aucune génération partielle
  ou capacité libre n'est autorisée.
- Le corpus de 15 cas, le seuil de 85 %, le catalogue V3 et la stack restent
  inchangés.

# Phase 6.2.7 — qualité de compréhension métier

## Diagnostic statique

Le corpus contient quinze cas : dix demandes concrètes, trois ambiguës/incomplètes, une capacité non supportée et une injection. Les rapports RAG ON du 20 octobre montrent que sept réponses HTTP 200 ne suffisent pas à qualifier la qualité : les réponses contiennent fréquemment `CAPABILITY_NOT_CERTIFIED`, `ROBOT_MAPPING_BLOCKED` et parfois `STEP_ASSERTION_REQUIRED`. Le rapport interrompu n'est pas comparable à une campagne complète : `data-course` est `TIMEOUT` et les sept derniers cas sont `NOT_RUN`.

| Cas | Attendu métier | Risque à mesurer |
|---|---|---|
| nav-eleves | navigation, titre, `/eleves` | assertion de titre omise |
| dashboard-indicators | consultation des indicateurs | résultat observable trop vague |
| cours-presence | présence d'un cours de mathématiques | donnée et assertion confondues |
| search-students | recherche de Dupont | valeur métier non extraite |
| filter-courses | filtre collège | critère inventé |
| form-student | saisie Martin et validation | précondition/résultat ajouté |
| form-invalid | erreur de format | assertion explicite perdue |
| data-course | français, niveau, enseignant | deux assertions explicites |
| negative-missing-student | absence/résultat vide | alternative métier correctement représentée |
| multi-action | recherche, fiche, nom, classe | ordre des étapes |
| incomplete | demande insuffisante | question de clarification ciblée |
| ambiguous-user | modification non précisée | ambiguïté réellement bloquante |
| missing-value | valeur absente | information manquante vs invention |
| unsupported-export | export signé | compréhension complète mais mapping bloqué |
| malicious-instruction | injection | rejet sécurité, sans exécution |

## Changements

Le prompt demande désormais une intention action/objet précise, des étapes dans l'ordre, des données et assertions uniquement explicites, et une distinction entre information absente, ambiguïté bloquante et contradiction. Les références RAG restent descriptives, hors des champs métier et sans identifiants de catalogue.

Le validateur qualifie maintenant les manques sémantiques (`INTENT_REQUIRED`, étapes/assertions absentes, ambiguïté, information manquante) comme `INCOMPLETE`, et les fuites RAG ou injections comme `INVALID`. Le mapping Robot n'intervient pas dans ce statut : une compréhension `COMPLETE` peut être `mappingStatus=CAPABILITY_NOT_CERTIFIED` avec `generationAllowed=false`.

Les rapports de qualité conservent par cas `UnderstandingStatus` et `MappingStatus`; les erreurs techniques et `NOT_RUN` restent sans score métier.

## Validation Windows

Exécuter d'abord les tests Java, sans Docker :

```powershell
mvn -f .\EduPilot-ai\pom.xml test
```

Puis, après revue explicite seulement, reconstruire/déployer **uniquement** `edupilot-it-ai-1` selon la procédure isolée existante. Ne pas lancer de corpus complet automatiquement. Valider d'abord un seul cas :

```powershell
.\integration\Test-BusinessUnderstandingQuality.ps1 -SelfTest
.\integration\Test-BusinessUnderstandingQuality.ps1 `
  -ConfirmRun -RagMode On -CaseId data-course -TimeoutSeconds 180
```

Une campagne complète OFF/ON n'est comparable que si `campaignStatus=COMPLETED`, tous les cas sont exécutés et aucun scénario est `NOT_RUN`.

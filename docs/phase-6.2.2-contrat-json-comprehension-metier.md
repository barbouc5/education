# EduPilot 6.2.2 — Contrat JSON de compréhension métier

## Diagnostic confirmé

`BusinessTestUnderstanding.missingInformation` est un `List<String>`. Comme
`preconditions`, `testData`, `assertions`, `ambiguities`,
`clarificationQuestions` et `assumptions`, il doit donc être un tableau JSON de
chaînes. `steps` est un tableau d'objets `BusinessStep`; `steps[].data` est un
`List<String>`. `intent`, `steps[].action` et `steps[].assertion` sont des
chaînes.

Les 502 observés sont cohérents avec une valeur de `missingInformation` qui
n'est pas désérialisable comme liste. Le diagnostic sûr `JSON_STRUCTURE` couvre
ce cas, mais ne révèle volontairement ni la réponse brute ni son contenu.

## Contrat et traitement choisi

Le prompt exige maintenant explicitement `[]` pour toute liste vide et interdit
objets, nombres, booléens, `null` ou chaînes à la place d'un tableau.

Par compatibilité contrôlée, l'analyse Java accepte uniquement une variation
sans perte : une chaîne JSON unique pour un champ `List<String>` devient un
tableau d'un seul élément. Cela concerne `preconditions`, `testData`,
`assertions`, `ambiguities`, `clarificationQuestions`, `assumptions`,
`missingInformation` et `steps[].data`. Cette tolérance ne crée aucune valeur;
elle enveloppe exactement la chaîne fournie. Les champs de liste absents restent
des listes vides via le constructeur du record, pour préserver la compatibilité
historique. Le prompt demeure plus strict et demande que ces champs soient
explicitement présents sous forme de tableaux.

Tous les autres cas sont refusés avec `AI_RESPONSE_INVALID` : objet, nombre,
booléen, `null`, élément de tableau non textuel, `steps` non tableau ou étape
non objet. Les identifiants RAG `[catalog:...]` restent interdits par
`RAG_REFERENCE_LEAK` après désérialisation.

## Portée

Le mapping Robot n'est pas modifié. RAG OFF conserve le même pipeline sans
connaissance injectée. Aucun changement de modèle, catalogue certifié, Flyway,
PostgreSQL, volume, rapport Robot ou stack active n'est requis.

## Tests et validation Windows

Les tests couvrent `missingInformation` vide, absent, tableau, chaîne unique,
objet et nombre; les autres listes textuelles; les références RAG; le mapping
certifié/non certifié, les ambiguïtés et RAG OFF.

```powershell
Set-Location .\EduPilot-ai
mvn test '-Dtest=BusinessUnderstandingValidatorTest,TestSpecificationAnalysisServiceTest'
mvn test
git diff --check
```

Ne pas déployer ni relancer la campagne avant validation explicite.

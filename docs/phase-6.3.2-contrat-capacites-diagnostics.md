# EduPilot 6.3.2 — Contrat de capacités et diagnostics par étape

## Périmètre

Cette sous-phase modifie uniquement l'analyse métier et son mapping déterministe. Elle ne raccorde
pas le résultat au générateur historique, ne crée aucun scénario, ne publie rien et ne modifie ni
le catalogue Robot, ni sa certification, ni les données persistantes.

## Contrat

`BusinessCapabilityRequest` représente une capacité avant toute liaison à Robot. La version 6.3.2
reconnaît seulement :

- `NAVIGATION` ;
- `PAGE_TITLE_VERIFICATION` ;
- `SHELL_VERIFICATION` ;
- `UNSUPPORTED`, pour une action comprise mais hors couverture du mapper.

Les noms Robot restent dans une table de liaison interne au mapper. Ni une sortie LLM, ni une
référence RAG, ni un candidat reçu du client ne peut fournir cette liaison.

Chaque étape reçoit un `RobotStepMappingDiagnostic` avec un des états suivants :

- `MAPPED` : une capacité, un binding exact du snapshot projet et des arguments valides ;
- `CAPABILITY_MISSING` : capacité non prise en charge ou binding absent du snapshot ;
- `AMBIGUOUS` : plusieurs capacités ou plusieurs bindings exacts possibles ;
- `ARGUMENT_INVALID` : argument absent, arité, longueur ou valeur non autorisée ;
- `NOT_EVALUATED` : compréhension `INCOMPLETE` ou `INVALID`.

Pour préserver les consommateurs existants, `mappingStatus` conserve les anciennes valeurs
`CAPABILITY_NOT_CERTIFIED`, `MAPPING_AMBIGUOUS` et `MAPPING_ARGUMENT_INVALID`. Les champs additifs
`mappingDiagnosticStatus` et `mappingDiagnostics` portent les nouveaux états précis. Une
compréhension non complète vaut désormais `NOT_EVALUATED` dans les deux vues.

## Règles déterministes 6.3.2

- Les routes sont dérivées de l'action et de ses données d'entrée, puis vérifiées par rapport à la
  signature du mot-clé exact présent dans le snapshot du projet.
- `consulter` et `afficher` indiquent une navigation seulement si l'action mentionne explicitement
  une page, un écran, un menu ou un onglet. « Consulter le cours de français » reste donc une
  consultation de donnée non couverte et n'est pas transformée en navigation.
- Le titre attendu est extrait d'une assertion métier explicite. Une valeur présente seulement
  dans `steps[].data` n'est jamais convertie en résultat attendu.
- Plusieurs capacités placées dans une seule étape produisent `AMBIGUOUS` ; le mapper n'en choisit
  aucune arbitrairement.
- Un mapping partiel conserve ses étapes résolues pour le diagnostic, mais
  `generationAllowed` reste faux.

## Exemple

Avant 6.3.2, une recherche non couverte et un mot-clé réellement absent produisaient tous deux :

```json
{
  "mappingStatus": "CAPABILITY_NOT_CERTIFIED",
  "generationAllowed": false
}
```

Après 6.3.2, les champs existants restent présents et le diagnostic est explicite :

```json
{
  "mappingStatus": "CAPABILITY_NOT_CERTIFIED",
  "mappingDiagnosticStatus": "CAPABILITY_MISSING",
  "mappingDiagnostics": [
    {
      "stepIndex": 0,
      "status": "CAPABILITY_MISSING",
      "capability": {
        "stepIndex": 0,
        "type": "UNSUPPORTED",
        "target": "unsupported",
        "arguments": []
      },
      "keywordName": null,
      "ruleId": null,
      "message": "Capacité métier non couverte"
    }
  ],
  "generationAllowed": false
}
```

Pour une demande incomplète, le mapper ne tente aucune classification :

```json
{
  "understandingStatus": "INCOMPLETE",
  "mappingStatus": "NOT_EVALUATED",
  "mappingDiagnosticStatus": "NOT_EVALUATED",
  "generationAllowed": false
}
```

## Limites laissées à 6.3.3

- Le binding capacité → nom/signature Robot reste une table interne au mapper ; il devra devenir
  un registre de capacités explicite et testable.
- L'éligibilité complète du catalogue (version validée/activée, preuve physique, attestation
  courante et manifeste) n'est pas encore vérifiée par ce flux.
- Le catalogue actuel ne fournit toujours pas recherche, filtre, formulaire, sélection de fiche,
  lecture de champs, contrôle d'indicateurs ou export.
- Le mapping n'alimente pas encore `RobotPlan`, `RobotFileGenerator`, la persistance, la publication
  ou l'exécution.
- Le statut agrégé reprend le premier diagnostic bloquant dans l'ordre métier ; la liste par étape
  reste l'autorité lorsqu'un scénario contient plusieurs causes différentes.

## Validation locale

Sous Java 21, depuis `EduPilot-ai` :

```powershell
mvn -Dtest=BusinessToRobotMappingServiceTest,TestSpecificationAnalysisServiceTest,TestSpecificationResponseSerializationTest,BusinessUnderstandingValidatorTest test
```

Ces tests utilisent exclusivement des snapshots et réponses simulés. Ils ne nécessitent ni
PostgreSQL, ni Docker, ni Ollama.

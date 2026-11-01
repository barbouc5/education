# Étape 34.6 — réponse réelle gemma2:2b et composants Java

## Résultat disponible

Depuis Codex, `host.docker.internal` est résolu mais la requête de découverte
`GET /api/tags` échoue par fermeture de connexion (`RemoteDisconnected`), sans
réponse HTTP exploitable. Aucun POST de génération réelle n'a été lancé. Le test
réel est préparé pour le poste Windows ; son résultat reste à recevoir.

Aucun changement de production, prompt, mapping, timeout applicatif, permission,
certification ou donnée. Aucun démarrage de Runner/conteneur ni appel preview.

## Parcours applicatif exact et frontière du test

Le parcours de production est :

1. `RobotPlanPreviewController.preview` autorise via `RobotPlanPreviewService.authorize`
   (`PROJECT_ACCESS` et `CREATE_DRAFT`).
2. `TestSpecificationAnalysisService.analyzeWithEvidence` charge d'abord le catalogue
   via `ProjectRobotCatalogService.loadRequiredForGeneration`, qui exige V4.
3. RAG optionnel (désactivé dans le Compose Lab), puis
   `BusinessUnderstandingPromptBuilder.build(request.trim(), knowledge)`.
4. `RestTemplateOllamaClient.generateJson` transmet à l'URL configurée : modèle,
   prompt exact, `stream=false`, `format=json`, options `temperature=0`.
5. Le service normalise seulement l'encadrement Markdown complet, lit un unique
   JSON avec `FAIL_ON_TRAILING_TOKENS`, exige une racine objet, retire les anciens
   candidats Robot et applique les compatibilités structurelles existantes.
6. Conversion `BusinessTestUnderstanding`, promotion des assertions existantes,
   `BusinessUnderstandingValidator`, `BusinessToRobotMappingService`, puis
   `DeterministicRobotPlanAssembler` avec `RobotPlanValidator`.
7. La production ne persiste une preview qu'après ses contrôles supplémentaires,
   dont une nouvelle vérification V4. Le DRAFT constitue une autre opération.

Le test **n'appelle pas `analyzeWithEvidence`**, car le catalogue réel du Lab n'est
pas admissible. Il exerce ses composants métier séparément, dans le même ordre,
avec les vraies méthodes de normalisation et les vrais validateurs/mappings. La
lecture Jackson reprend exactement la configuration stricte du service. Il n'a
ni Spring context, ni service d'autorisation, ni connexion JDBC, ni service de
certification simulé ou réel. Il ne crée aucune attestation et ne change aucune
barrière d'admission de production.

Le catalogue est `RobotTestFixtures.catalogSnapshot()`, fixture mémoire des
contrats seed existants (navigation, shell, titre), avec `/cours` autorisé. Il
**ne représente pas le catalogue actuellement stocké dans PostgreSQL**, n'est pas
certifié et ne prouve pas l'existence physique des keywords. Les IDs de keywords
peuvent varier à chaque lancement sans effet sur le prompt, qui ne les contient pas.

## Cas et assertions

Demande synthétique sans donnée sensible :

> Ouvrir la page des cours et vérifier que son titre est « Cours ».

Le titre attendu est une donnée de ce test de composants ; aucune vérification de
la véritable page web n'est réalisée. Le prompt complet provient du véritable
`BusinessUnderstandingPromptBuilder`, sans réécriture, avec références RAG vides
comme dans le Lab. Le vrai client Ollama est utilisé, sans retry ni fallback.

Pour réussir, le modèle doit produire une compréhension admise, le mapping et
l'assemblage doivent réussir, et le plan doit comporter exactement les valeurs
utiles suivantes : navigation vers `/cours` et vérification de titre `Cours`.
Un simple HTTP 200 ou un plan n'ayant pas couvert cette vérification ne suffit pas.
Un refus reste un test échoué avec diagnostics, jamais une invitation à relâcher
le contrat ou à lancer une exécution Robot.

## Exécution locale — une seule commande

Prérequis : Maven et JDK 21 disponibles dans le terminal, Ollama déjà lancé sur
le poste avec `gemma2:2b`. Aucun conteneur n'est démarré par le script.
Depuis la racine du dépôt sous Windows PowerShell 5.1 :

```powershell
powershell.exe -NoProfile -File .\integration\Test-OllamaBusinessPipeline.ps1 -Trials 1
```

Le script lit seulement les paramètres publics du Compose Lab, vérifie URL et
modèle attendus et appelle le même Ollama via `127.0.0.1:11434` : l'alias
`host.docker.internal` du Compose est destiné aux conteneurs, tandis que Maven
s'exécute ici directement sur Windows. Il ne lit aucun `.env`, mot de passe ou clé.
Le réseau Docker du Lab n'est donc pas retesté par ce lancement hôte.

Le test est protégé par `edupilot.lab.ollama.enabled=true` et est ignoré lors d'un
`mvn test` normal. Le script sélectionne uniquement
`OllamaBusinessUnderstandingLabTest`. Les délais 5 s de connexion / 180 s de lecture
sont des limites du harnais de diagnostic, pas une modification de la configuration
applicative. Aucun réessai automatique : un seul appel Ollama par lancement.

## Captures et lecture du résultat

Chaque lancement crée un nouveau répertoire ignoré par Git sous
`integration/reports/ollama-pipeline/<date-UUID>/`. Aucun écrasement d'une capture
antérieure. Les fichiers restent locaux :

- `prompt.txt` : prompt intégral issu du builder.
- `ollama-request.json` : corps réellement construit par le client existant.
- `ollama-http-response.json` : enveloppe HTTP brute reçue, utile pour examiner
  notamment `done` et `done_reason` ; absente si aucune réponse n'est reçue.
- `ollama-response.txt` : champ `response` textuel non modifié.
- `normalized-response.txt` : résultat de la seule normalisation existante.
- `report.json` : étapes, compréhension, validations, mappings et diagnostics,
  assemblage et contrôle des deux actions attendues.

Le client diagnostic existant capture la requête en best effort : si ce fichier
manque, examiner les logs et `prompt.txt`, sans prétendre disposer d'une capture
complète. La capture du corps de réponse n'ajoute aucune interprétation au modèle.
Les fichiers ne contiennent aucun secret de configuration, mais restent des données
locales de diagnostic à examiner avant partage.

| Étape | Résultat à lire | Ce qu'elle prouve |
|---|---|---|
| Transport | `httpStatus`, `transport`, éventuellement `transportCategory` | Connexion/HTTP/timeout, pas validité métier |
| Syntaxe | `jsonSyntax`, `errorStage` | Parsing strict après normalisation autorisée |
| Racine | `rootObject` | Objet, distinct d'un tableau JSON syntaxiquement valide |
| Structure métier | `businessSchema` | Conversion et compatibilités structurelles existantes |
| Métier | `businessValidation`, `understanding` | Actions/assertions, informations absentes et ambiguïtés |
| Robot | `mapping` | Capacités, keywords, arguments et blocages de la fixture |
| Plan | `assembly` | Plan complet ou refus explicite, traces et diagnostics |
| Attentes du cas | `expectedNavigationPresent`, `expectedTitleAssertionPresent` | Couverture du besoin représentatif |
| Verdict isolé | `outcome` | `ASSEMBLED`, `REFUSED`, `PLAN_EXPECTATION_MISMATCH` ou `ERROR` |

`jsonSyntax` n'est pas un contrôle de l'enveloppe HTTP, mais du texte produit par le
modèle après normalisation. L'étape structurelle peut accepter un objet incomplet
qui sera ensuite refusé par le validateur métier. Les étapes non atteintes restent
`NOT_RUN`. Sur erreur, `errorType` et `errorStage` distinguent parsing, schéma et
transport ; les catégories Jackson internes ne remplacent pas cette distinction.
Le verdict n'atteste jamais V4, V17, persistance preview, création DRAFT ou Robot.

## Vérifications Codex

Compilation du nouveau test et exécution, hors réseau, des tests de service et de
contrat preview : commande Maven hors ligne, JDK 21, sur copie temporaire du module :

```text
mvn -o -f <copie-temporaire>/pom.xml -Dtest=OllamaBusinessUnderstandingLabTest,TestSpecificationAnalysisServiceTest,RobotPlanPreviewAnalysisContractTest test
```

Résultat : 66 tests réussis, 1 test réel ignoré volontairement, aucun échec.
Le parsing strict et les contrats preview restent couverts. PowerShell 5.1 n'est
pas disponible dans l'environnement Codex ; son exécution et la génération réelle
restent à vérifier sur Windows. Aucune conclusion de succès du modèle ne peut être
tirée de ces résultats hors ligne.

Après réception du `report.json` et de la réponse brute, analyser la première étape
en échec avant toute proposition de correction. La validation Preview → DRAFT
restera une phase distincte après une véritable certification V4.

## Évolution 34.7

Le script accepte désormais `-Trials` (5 par défaut), conserve chaque essai dans
un sous-dossier `trial-N` et génère un `summary.json` agrégé. Les refus métier sont
conservés, sans retry correctif. Le validateur comprend maintenant le contrôle
borné des exigences explicites. Voir [le rapport de fidélité](ollama-lab-business-fidelity.md)
pour les règles, les résultats automatisés et le protocole de cinq essais réels.

# EduPilot Web

Application métier de démonstration utilisée comme cible par les suites Robot Framework conservées dans `e2e`.

Validation locale :

```powershell
Set-Location 'D:\dev\IA\EduPilot-project\EduPilot-web'
npm ci
npm run build
npm start
```

L'application reste disponible sur :

```text
http://localhost:4200
```

La création et l'exécution des scénarios ont été déplacées vers `EduPilot-test-web` sur le port 4300.

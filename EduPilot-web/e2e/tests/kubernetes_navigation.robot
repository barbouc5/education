*** Settings ***
Resource        ../resources/common.robot
Test Setup      Ouvrir le navigateur
Test Teardown   Fermer le navigateur avec diagnostic

*** Test Cases ***
La navigation Kubernetes affiche EduPilot-web
    Aller a la page EduPilot    /dashboard
    Verifier le shell EduPilot
    Verifier le titre de page    Dashboard temps reel

    Click    css=.nav a[href="/eleves"]
    Wait For Elements State    css=app-eleves    visible    timeout=10s
    Verifier le titre de page    Suivi individuel premium
    Wait For Elements State    css=input[placeholder="Rechercher un eleve..."]    visible    timeout=10s

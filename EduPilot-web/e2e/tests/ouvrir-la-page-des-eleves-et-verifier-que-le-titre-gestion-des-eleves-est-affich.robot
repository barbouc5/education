*** Settings ***
Resource    ../resources/common.robot
Test Setup    Ouvrir le navigateur
Test Teardown    Fermer le navigateur avec diagnostic

*** Test Cases ***
Ouvrir la page des élèves et vérifier que le titre GESTION DES ELEVES est affiché
    Aller a la page EduPilot    /eleves
    Verifier le shell EduPilot
    Verifier le titre de page    GESTION DES ELEVES

*** Settings ***
Library     Browser
Library     ../P37BrowserKeywords.py
Resource    /tests/resources/common.robot

*** Keywords ***
Open P3.7 Workflow Center
    Ouvrir le navigateur
    Aller a la page EduPilot    /
    Inject P37 Admin Token Into Session Storage
    Aller a la page EduPilot    /scenarios

Close P3.7 Browser With Diagnostics
    Fermer le navigateur avec diagnostic

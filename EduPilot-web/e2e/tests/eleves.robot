*** Settings ***
Resource        ../resources/common.robot
Test Setup      Ouvrir le navigateur
Test Teardown   Fermer le navigateur avec diagnostic

*** Test Cases ***
Les eleves migres sont affiches depuis le vrai backend
    ${response_promise}=    Promise To    Wait For Response    **/api/eleves
    Aller a la page EduPilot    /eleves
    ${response}=    Wait For    ${response_promise}
    Should Be Equal As Integers    ${response.status}    200

    Get Text    css=app-student-table    contains    Alice Leclerc
    Get Text    css=app-student-table    contains    Paul Bernard
    Get Text    css=app-student-table    contains    Claire Dubois
    Get Text    css=app-student-table    contains    ELEV001
    Get Text    css=app-student-table    contains    ELEV002
    Get Text    css=app-student-table    contains    ELEV003

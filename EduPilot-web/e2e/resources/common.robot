*** Settings ***
Library     Browser

*** Variables ***
${BASE_URL}          %{BASE_URL=http://web}
${BROWSER}           %{BROWSER=chromium}
${HEADLESS}          %{HEADLESS=true}
${VIEWPORT_WIDTH}    %{VIEWPORT_WIDTH=1440}
${VIEWPORT_HEIGHT}   %{VIEWPORT_HEIGHT=1000}

*** Keywords ***
Ouvrir le navigateur
    New Browser    ${BROWSER}    headless=${HEADLESS}
    New Context    viewport={'width': ${VIEWPORT_WIDTH}, 'height': ${VIEWPORT_HEIGHT}}
    New Page

Fermer le navigateur avec diagnostic
    Run Keyword If Test Failed    Take Screenshot    filename=${OUTPUT DIR}/failure-{index}.png    fullPage=${TRUE}
    Close Browser

Aller a la page EduPilot
    [Arguments]    ${path}
    Go To    ${BASE_URL}${path}

Verifier le shell EduPilot
    Wait For Elements State    text=Scholar IA    visible    timeout=10s
    Get Text    css=.nav    contains    Dashboard
    Get Text    css=.nav    contains    Eleves

Verifier le titre de page
    [Arguments]    ${title}
    ${actual}=    Get Text    css=app-page-header
    Should Contain    ${actual}    ${title}    ignore_case=True

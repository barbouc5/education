*** Test Cases ***
COURS matches Cours
    Should Contain    COURS    Cours    ignore_case=True

Incorrect title is rejected
    Run Keyword And Expect Error    *    Should Contain    COURS    Eleves    ignore_case=True

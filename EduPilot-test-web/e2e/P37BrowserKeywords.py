"""Secret-safe browser setup keywords for the P3.7 Robot Framework bench."""

import os

from robot.api.deco import keyword
from robot.libraries.BuiltIn import BuiltIn


class P37BrowserKeywords:
    @keyword("Inject P37 Admin Token Into Session Storage")
    def inject_p37_admin_token_into_session_storage(self):
        token = os.environ.get("P37_E2E_ADMIN_TOKEN", "")
        if not token:
            raise AssertionError("P37_E2E_ADMIN_TOKEN is not configured for the browser container")

        browser = BuiltIn().get_library_instance("Browser")
        # Direct call keeps the secret out of Robot keyword arguments and reports.
        browser.evaluate_javascript(
            None,
            "(value) => window.sessionStorage.setItem('edupilot-admin-token', value)",
            token,
        )

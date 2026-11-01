"""Security wiring contracts. No secrets, containers, database or model calls."""
from pathlib import Path
import json
import unittest

ROOT = Path(__file__).resolve().parents[1]


class SecurityContextConfigurationTest(unittest.TestCase):
    def test_context_route_is_proxied_without_injecting_a_technical_identity(self):
        for path in ('EduPilot-test-web/nginx.conf', 'integration/dev-test-web.nginx.conf'):
            nginx = (ROOT / path).read_text()
            self.assertIn('location /api/security/', nginx)
            self.assertIn('Cache-Control "no-store"', nginx)
            self.assertNotIn('X-EduPilot-Admin-Token', nginx)
            self.assertNotIn('X-User-Id', nginx)
        proxy = json.loads((ROOT / 'EduPilot-test-web/proxy.local.json').read_text())
        self.assertEqual(proxy['/api/security'], proxy['/api/test-projects'])

    def test_ui_features_no_longer_request_a_technical_credential(self):
        for path in (ROOT / 'EduPilot-test-web/src/app/features').rglob('*.ts'):
            if 'spec-runner' not in path.name:
                self.assertNotIn('getAdminToken(', path.read_text(), str(path))
        service = (ROOT / 'EduPilot-test-web/src/app/core/services/security-context.service.ts').read_text()
        self.assertIn("'/api/security/me'", service)
        for storage in ('localStorage', 'sessionStorage', 'X-EduPilot-Admin-Token'):
            self.assertNotIn(storage, service)
        deletion = (ROOT / 'EduPilot-test-web/src/app/shared/ui/deletion.service.ts').read_text()
        self.assertNotIn('X-EduPilot-Admin-Token', deletion)

    def test_verify_checks_public_security_context_through_angular_proxy(self):
        script = (ROOT / 'integration/Test-EduPilotDev.ps1').read_text()
        self.assertIn('http://127.0.0.1:14300/api/security/me?projectId=$project', script)
        self.assertIn('Assert-ITSecurityContextContract $identity $project', script)
        self.assertIn('SECURITY_CONTEXT_UNAVAILABLE', script)

    def test_shared_deployment_keeps_explicit_startup_barriers(self):
        runtime = (ROOT / 'deploy/kubernetes/base/runtime.yaml').read_text()
        self.assertIn('EDUPILOT_SECURITY_LOCAL_MOCK_ENABLED: "false"', runtime)
        self.assertIn('EDUPILOT_SECURITY_SHARED_REQUIRED: "true"', runtime)
        self.assertIn('EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED: "false"', runtime)
        self.assertIn('EDUPILOT_LOCAL_CATALOG_MAINTENANCE_ENABLED: "false"', runtime)
        bootstrap = (ROOT / 'EduPilot-ai/src/main/java/com/scholarmba/ai/operations/SharedSecurityStartupCheck.java').read_text()
        self.assertIn('SHARED_IDENTITY_PROVIDER_REQUIRED', bootstrap)


if __name__ == '__main__':
    unittest.main(verbosity=2)

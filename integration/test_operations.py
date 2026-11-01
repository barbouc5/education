"""No real secrets/cluster/database. Atomic API fixtures and deployment contracts."""
import base64
import copy
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('initializer', ROOT / 'deploy/kubernetes/bootstrap/initialize_hmac.py')
initializer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(initializer)


class API:
    def __init__(self):
        self.objects = {}
        self.lock = threading.Lock()
        self.created = []

    def get(self, kind, name):
        with self.lock:
            return copy.deepcopy(self.objects.get((kind, name)))

    def create(self, kind, body):
        with self.lock:
            key = kind, body['metadata']['name']
            if key in self.objects:
                return False
            self.objects[key] = copy.deepcopy(body)
            self.created.append(key)
            return True


class SecretLifecycleTest(unittest.TestCase):
    def test_first_install_explicitly_authorized(self):
        api = API()
        with self.assertRaisesRegex(RuntimeError, 'FIRST_INSTALL_AUTHORIZATION_REQUIRED'):
            initializer.ensure(api)
        self.assertEqual(api.created, [])
        self.assertEqual(initializer.ensure(api, True), 'INITIALIZED')
        initializer.validate(api.get('secrets', initializer.SECRET))

    def test_existing_secret_survives_restart_and_update_byte_for_byte(self):
        api = API(); initializer.ensure(api, True)
        original = copy.deepcopy(api.objects)
        self.assertEqual(initializer.ensure(api), 'REUSED')
        self.assertEqual(initializer.ensure(api, True), 'REUSED')
        self.assertEqual(api.objects, original)
        self.assertEqual(len(api.created), 2)

    def test_lost_secret_never_regenerated(self):
        api = API(); initializer.ensure(api, True)
        del api.objects['secrets', initializer.SECRET]
        with self.assertRaisesRegex(RuntimeError, 'SECRET_LOST_RESTORE_REQUIRED'):
            initializer.ensure(api, True)
        self.assertEqual(len(api.created), 2)

    def test_preprovisioned_secret_is_adopted_without_replacing_it(self):
        api = API(); initializer.ensure(api, True)
        original = api.get('secrets', initializer.SECRET)
        del api.objects['configmaps', initializer.MARKER]
        self.assertEqual(initializer.ensure(api), 'REUSED')
        self.assertEqual(api.get('secrets', initializer.SECRET), original)
        del api.objects['secrets', initializer.SECRET]
        with self.assertRaisesRegex(RuntimeError, 'SECRET_LOST_RESTORE_REQUIRED'):
            initializer.ensure(api, True)

    def test_invalid_existing_secret_is_not_replaced(self):
        api = API(); initializer.ensure(api, True)
        api.objects['secrets', initializer.SECRET]['data'][initializer.PREFIX + 'integrity-key'] = base64.b64encode(b'short').decode()
        with self.assertRaisesRegex(RuntimeError, 'SECRET_INVALID_RESTORE_REQUIRED'):
            initializer.ensure(api, True)
        self.assertEqual(len(api.created), 2)

    def test_concurrent_initialization_elects_one_writer(self):
        api = API()
        def attempt(_):
            try:
                return initializer.ensure(api, True)
            except RuntimeError as error:
                return str(error)
        with ThreadPoolExecutor(max_workers=8) as pool:
            results = list(pool.map(attempt, range(32)))
        self.assertEqual(results.count('INITIALIZED'), 1)
        self.assertEqual(api.created.count(('secrets', initializer.SECRET)), 1)
        self.assertTrue(set(results) <= {'INITIALIZED', 'REUSED', 'D6_INITIALIZATION_BUSY_OR_INTERRUPTED', 'D6_SECRET_LOST_RESTORE_REQUIRED'})


class OperationsContractTest(unittest.TestCase):
    def test_no_browser_token_storage_or_prompt(self):
        service = (ROOT / 'EduPilot-test-web/src/app/core/services/test-project.service.ts').read_text()
        page = (ROOT / 'EduPilot-test-web/src/app/features/projects/projects.component.ts').read_text()
        self.assertNotIn('sessionStorage.getItem', service)
        self.assertNotIn('sessionStorage.setItem', service)
        self.assertIn("getAdminToken(): string { return ''; }", service)
        self.assertNotIn('type="password"', page)
        self.assertNotIn('saveToken(', page)

    def test_runtime_has_no_kubernetes_api_credential_or_host_socket(self):
        documents = (ROOT / 'deploy/kubernetes/base/workloads.yaml').read_text().split('\n---\n')
        self.assertEqual(len(documents), 4)
        for document in documents:
            deployment = json.loads(document)
            pod = deployment['spec']['template']['spec']
            self.assertFalse(pod['automountServiceAccountToken'])
            self.assertTrue(pod['securityContext']['runAsNonRoot'])
            for container in pod['containers']:
                self.assertTrue(container['securityContext']['readOnlyRootFilesystem'])
                self.assertFalse(container['securityContext']['allowPrivilegeEscalation'])
                self.assertIn('readinessProbe', container)
                self.assertIn('startupProbe', container)
                self.assertIn('livenessProbe', container)
            self.assertNotIn('hostPath', document)
            self.assertNotIn('docker.sock', document)

    def test_cluster_never_enables_local_mock_and_keeps_d6_required(self):
        runtime = (ROOT / 'deploy/kubernetes/base/runtime.yaml').read_text()
        for name in ('EDUPILOT_SECURITY_LOCAL_MOCK_ENABLED', 'EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED', 'EDUPILOT_LOCAL_CATALOG_MAINTENANCE_ENABLED'):
            self.assertIn(name + ': "false"', runtime)
        self.assertIn('deterministic-preview.required=true', runtime)
        self.assertIn('EDUPILOT_SECURITY_SHARED_REQUIRED: "true"', runtime)
        self.assertNotIn('kind: Ingress', runtime)

    def test_normal_lifecycle_has_no_key_generation_branch_for_existing_state(self):
        script = (ROOT / 'integration/EduPilot.ps1').read_text()
        self.assertIn('Assert-ITInstallationState', script)
        self.assertIn('if ($fresh)', script)
        self.assertIn('if (-not $ConfirmRotation)', script)
        self.assertIn("'config', '--quiet'", script)
        self.assertIn('migration-command=validate', script)
        self.assertIn('CreateAiPreview:$Functional', script)
        self.assertNotIn("@('down'", script)

    def test_multiproject_check_is_explicit_and_reuses_real_preview_contract(self):
        script = (ROOT / 'integration/EduPilot.ps1').read_text()
        preview = (ROOT / 'integration/Test-EduPilotDev.ps1').read_text()
        self.assertIn('[switch]$MultiProject', script)
        self.assertIn('MULTIPROJECT_REQUIRES_VERIFY_FUNCTIONAL', script)
        self.assertIn('MULTIPROJECT_CREATE_EXPECTED_201', script)
        self.assertIn('MULTIPROJECT_ELIGIBILITY_PROJECT_MISMATCH', script)
        self.assertIn('-ProjectId $created.id -CreateDeterministicPreview -CreateAiPreview', script)
        self.assertIn('$project = $ProjectId.ToString()', preview)
        self.assertIn('Assert-ITPreviewContract $preview $project $Route $title', preview)
        self.assertNotIn('from-deterministic-preview', script)

    def test_kustomize_renders_all_three_variants_without_cluster(self):
        executable = os.environ.get('KUSTOMIZE') or shutil.which('kustomize')
        if not executable:
            self.skipTest('kustomize not installed')
        for directory in ('deploy/kubernetes', 'deploy/kubernetes/overlays/kubernetes', 'deploy/kubernetes/bootstrap'):
            result = subprocess.run([executable, 'build', directory], cwd=ROOT, text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, directory + ': ' + result.stderr)
            self.assertNotIn('edupilot-p37', result.stdout)
            self.assertNotIn('ollama-lab', result.stdout)


if __name__ == '__main__':
    unittest.main(verbosity=2)

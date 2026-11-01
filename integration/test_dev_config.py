"""IT dev Compose contract; renders placeholders only, never starts a container.

Run: python integration/test_dev_config.py
"""
import json
import os
import re
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent


def startup_dns_errors(services, configurations):
    """Static Nginx upstreams must already be started by the dependency DAG."""
    def ancestors(name, visiting=()):
        if name in visiting:
            raise ValueError('Compose dependency cycle: ' + ' -> '.join((*visiting, name)))
        result = set()
        for dependency in services[name].get('depends_on', {}):
            result.add(dependency)
            result.update(ancestors(dependency, (*visiting, name)))
        return result

    errors = []
    for name, configuration in configurations.items():
        started = ancestors(name)
        for host in re.findall(r'proxy_pass\s+https?://([A-Za-z][A-Za-z0-9_-]*):', configuration):
            if host in services and host not in started:
                errors.append(f'{name}: static upstream {host} is not a startup dependency')
    return errors


def render(file, extra=None):
    environment = {key: value for key, value in os.environ.items()
                   if not key.startswith(('IT_', 'COMPOSE_', 'LAB_', 'P37_'))}
    environment.update({
        'IT_POSTGRES_PASSWORD': 'test-placeholder-not-a-secret',
        'IT_ROBOT_RUNNER_TOKEN': 'test-placeholder-not-a-secret',
        'IT_EDUPILOT_ADMIN_TOKEN': 'test-placeholder-not-a-secret',
        'IT_RUNNER_ED25519_PRIVATE_DER': '/tmp/it-config-test/private.der',
        'IT_RUNNER_ED25519_PUBLIC_DER': '/tmp/it-config-test/public.der',
        'IT_DESIGN_HMAC_DIRECTORY': '/tmp/it-config-test/design',
    })
    environment.update(extra or {})
    # An empty env file prevents auto-loading the repository's real .env file.
    with tempfile.TemporaryDirectory() as directory:
        empty = Path(directory) / 'empty.env'
        empty.write_text('')
        command = ['docker', 'compose', '--env-file', str(empty)]
        if file == 'docker-compose.integration.yml':
            command += ['-p', 'edupilot-it']
        result = subprocess.run(command + ['-f', file, 'config', '--format', 'json'],
                                cwd=ROOT, env=environment, capture_output=True, text=True)
    if result.returncode:
        raise RuntimeError('Compose rendering failed; no service was started')
    return json.loads(result.stdout)


class DevConfigurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.config = render('docker-compose.dev.yml')
        cls.base = render('docker-compose.integration.yml')
        cls.services = cls.config['services']
        cls.ai = cls.services['ai']['environment']

    def test_one_it_stack_and_six_existing_services(self):
        self.assertEqual(self.config['name'], 'edupilot-it')
        self.assertEqual(set(self.services), {'postgres', 'api', 'web', 'ai', 'test-web', 'robot-runner'})
        self.assertNotIn('egress-sentinel', self.services)

    def test_existing_database_and_four_volumes_fail_closed(self):
        for key in ['it_postgres', 'it_suites', 'it_resources', 'it_results']:
            self.assertEqual(self.config['volumes'][key]['name'], self.base['volumes'][key]['name'])
            self.assertTrue(self.config['volumes'][key]['external'])
        self.assertEqual(set(self.config['volumes']), set(self.base['volumes']))
        self.assertEqual(self.services['postgres'], self.base['services']['postgres'])

    def test_network_is_only_the_existing_it_network(self):
        self.assertEqual(set(self.config['networks']), {'it_network'})
        self.assertEqual(self.config['networks']['it_network']['name'], 'edupilot-it-network')
        self.assertTrue(self.config['networks']['it_network']['external'])
        for service in self.services.values():
            self.assertEqual(set(service['networks']), {'it_network'})
            self.assertNotIn('network_mode', service)
            self.assertFalse(service.get('privileged', False))

    def test_ports_are_loopback_and_target_avoids_p37(self):
        expected = {'postgres': '15432', 'web': '14201', 'ai': '18082',
                    'test-web': '14300', 'robot-runner': '18090'}
        for name, port in expected.items():
            ports = self.services[name]['ports']
            self.assertEqual(len(ports), 1)
            self.assertEqual((ports[0]['host_ip'], ports[0]['published']), ('127.0.0.1', port))
        self.assertFalse(self.services['api'].get('ports'))

    def test_no_other_environment_in_rendered_config(self):
        text = json.dumps(self.config)
        self.assertNotIn('edupilot-p37', text)
        self.assertNotIn('ollama-lab', text)
        self.assertNotIn('p37-egress-sentinel', text)

    def test_signature_is_mandatory_external_configtree_not_env_key(self):
        self.assertEqual(self.ai['SPRING_CONFIG_ADDITIONAL_LOCATION'], 'file:/run/config/it-design.properties')
        properties = (ROOT / 'integration/dev-design.properties').read_text()
        self.assertIn('spring.config.import=configtree:/run/secrets/it-design/', properties)
        self.assertIn('edupilot.robot.deterministic-preview.integrity-key-id=${IT_DESIGN_HMAC_KEY_ID:it-design-hmac-v1}', properties)
        self.assertEqual(self.ai['IT_DESIGN_HMAC_KEY_ID'], 'it-design-hmac-v1')
        configuration = next(v for v in self.services['ai']['volumes'] if v['target'] == '/run/config/it-design.properties')
        self.assertTrue(configuration['read_only'])
        self.assertFalse(configuration['bind']['create_host_path'])
        for key in ['DETERMINISTIC_PREVIEW_INTEGRITY_KEY', 'DETERMINISTIC_PREVIEW_INTEGRITY_KEY_ID',
                    'DETERMINISTIC_PREVIEW_INTEGRITY_PREVIOUS_KEYS']:
            self.assertNotIn(key, self.ai)
        mount = next(v for v in self.services['ai']['volumes'] if v['target'] == '/run/secrets/it-design')
        self.assertTrue(mount['read_only'])
        self.assertEqual(mount['source'], '/tmp/it-config-test/design')
        self.assertFalse(mount['bind']['create_host_path'])

    def test_local_identity_and_explicit_permission_ceiling(self):
        self.assertEqual(self.ai['SPRING_PROFILES_ACTIVE'], 'local')
        self.assertEqual(self.ai['EDUPILOT_SECURITY_LOCAL_MOCK_ENABLED'], 'true')
        self.assertEqual(self.ai['EDUPILOT_SECURITY_LOCAL_MOCK_ACTOR_ID'], '00000000-0000-0000-0000-000000000002')
        self.assertEqual(self.ai['EDUPILOT_SECURITY_LOCAL_MOCK_PROJECTS'], '00000000-0000-0000-0000-000000000001')
        self.assertEqual(set(self.ai['EDUPILOT_SECURITY_LOCAL_MOCK_PERMISSIONS'].split(',')),
                         {'PROJECT_ACCESS', 'CREATE_DRAFT', 'VALIDATE_SCENARIO', 'PREPARE_ROBOT_SOURCE',
                          'PUBLISH_SCENARIO', 'EXECUTE_SCENARIO'})
        self.assertEqual(self.ai['EDUPILOT_SECURITY_LOCAL_MOCK_CREATOR_PROJECT_GRANTS_ENABLED'], 'true')

    def test_identity_can_match_existing_it_previews(self):
        config = render('docker-compose.dev.yml', {'IT_LOCAL_ACTOR_ID': '00000000-0000-0000-0000-000000000003'})
        self.assertEqual(config['services']['ai']['environment']['EDUPILOT_SECURITY_LOCAL_MOCK_ACTOR_ID'],
                         '00000000-0000-0000-0000-000000000003')

    def test_v4_trust_credentials_and_persistence_unchanged(self):
        original = self.base['services']['ai']['environment']
        for key in original:
            if key.startswith(('SPRING_DATASOURCE_', 'ROBOT_CERTIFICATION_', 'ROBOT_RUNNER_')) or key == 'EDUPILOT_ADMIN_TOKEN':
                self.assertEqual(self.ai[key], original[key], key)
        self.assertEqual(self.config['secrets'], self.base['secrets'])
        self.assertEqual(self.services['ai']['secrets'], self.base['services']['ai']['secrets'])
        self.assertEqual(self.ai['EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED'], 'true')
        self.assertEqual(self.ai['EDUPILOT_LOCAL_CATALOG_MAINTENANCE_ENABLED'], 'true')
        self.assertEqual(set(self.ai['EDUPILOT_SECURITY_LOCAL_OPERATIONS'].split(',')),
                         {'MANAGE_PROJECT', 'DELETE_DRAFT', 'ARCHIVE_SCENARIO',
                          'PREPARE_ROBOT_SOURCE', 'PUBLISH_SCENARIO', 'EXECUTE_SCENARIO', 'MANAGE_CATALOG'})
        self.assertNotIn('SPRING_FLYWAY_ENABLED', self.ai)

    def test_runner_reused_without_rebuild_or_image_change(self):
        runner = self.services['robot-runner']
        original = self.base['services']['robot-runner']
        self.assertNotIn('build', runner)
        self.assertEqual(runner['pull_policy'], 'never')
        for key in ['image', 'environment', 'secrets', 'volumes']:
            self.assertEqual(runner[key], original[key], key)

    def test_real_ollama_config_has_no_diagnostic_capture(self):
        self.assertEqual(self.ai['OLLAMA_API_URL'], 'http://host.docker.internal:11434/api/generate')
        self.assertEqual(self.ai['OLLAMA_MODEL'], 'gemma2:2b')
        self.assertEqual(self.ai['OLLAMA_DIAGNOSTIC_CAPTURE_FILE'], '')
        self.assertIn('host.docker.internal=host-gateway', self.services['ai']['extra_hosts'])

    def test_dependency_chain_waits_for_health(self):
        for service, dependency in [('api', 'postgres'), ('web', 'api'), ('robot-runner', 'web'),
                                    ('ai', 'postgres'), ('ai', 'robot-runner'), ('test-web', 'ai')]:
            self.assertEqual(self.services[service]['depends_on'][dependency]['condition'], 'service_healthy')
        for service in self.services.values():
            self.assertIn('healthcheck', service)
            self.assertTrue(service['healthcheck']['test'])

    def test_dev_nginx_keeps_existing_routes(self):
        nginx = (ROOT / 'integration/dev-test-web.nginx.conf').read_text()
        for route in ['/api/robot-scenarios', '/api/robot-executions', '/api/test-projects']:
            self.assertIn('location ' + route, nginx)
        self.assertEqual(nginx.count('proxy_pass $ai_upstream;'), 4)
        self.assertIn('proxy_read_timeout 300s;', nginx)
        self.assertIn('try_files $uri $uri/ /index.html;', nginx)
        mount = self.services['test-web']['volumes'][0]
        self.assertTrue(mount['read_only'])

    def test_nginx_has_no_hidden_startup_dependency_or_compose_cycle(self):
        configurations = {}
        for name in ['web', 'test-web']:
            mount = next(v for v in self.services[name]['volumes']
                         if v['target'] == '/etc/nginx/conf.d/default.conf')
            self.assertTrue(mount['read_only'])
            self.assertFalse(mount['bind']['create_host_path'])
            configurations[name] = Path(mount['source']).read_text()
            self.assertIn('resolver 127.0.0.11 valid=5s ipv6=off;', configurations[name])
            self.assertIn('proxy_pass $ai_upstream;', configurations[name])
        self.assertEqual(startup_dns_errors(self.services, configurations), [])

    def test_startup_guard_detects_the_original_web_failure(self):
        original = (ROOT / 'EduPilot-web/nginx.conf').read_text()
        self.assertEqual(startup_dns_errors(self.services, {'web': original}),
                         ['web: static upstream ai is not a startup dependency'])

    def test_target_web_routes_and_uri_are_preserved(self):
        nginx = (ROOT / 'integration/dev-web.nginx.conf').read_text()
        self.assertIn('location /api/commentaires', nginx)
        self.assertIn('location /api/ {', nginx)
        self.assertIn('proxy_pass $api_upstream;', nginx)
        # No URI suffix: preserve the original path/query rather than replacing it.
        self.assertIn('set $ai_upstream http://ai:8082;', nginx)
        self.assertIn('set $api_upstream http://api:8080;', nginx)
        self.assertIn('try_files $uri $uri/ /index.html;', nginx)

    def test_key_provisioning_is_explicit_and_cannot_overwrite(self):
        script = (ROOT / 'integration/Initialize-ITDesignKey.ps1').read_text()
        self.assertIn('[switch]$Create', script)
        self.assertIn('[IO.FileMode]::CreateNew', script)
        self.assertIn('$existing.Count -eq 0 -and $Create', script)
        self.assertIn('RandomNumberGenerator', script)
        self.assertIn('integrity-previous-keys', script)
        self.assertNotIn('docker ', script)

    def test_host_local_configuration_is_not_baked_into_ai(self):
        self.assertIn('**/application-local.yml', (ROOT / 'EduPilot-ai/.dockerignore').read_text())

    def test_functional_hmac_probe_is_explicit_and_never_creates_a_draft(self):
        script = (ROOT / 'integration/Test-EduPilotDev.ps1').read_text()
        self.assertIn('[switch]$CreateDeterministicPreview', script)
        self.assertIn('if ($CreateDeterministicPreview)', script)
        self.assertIn('$scope/deterministic-previews', script)
        self.assertIn('[int]$Response.StatusCode -ne 201', script)
        self.assertIn('$Response.RawContentStream.ToArray()', script)
        self.assertIn('[Text.UTF8Encoding]::new($false, $true)', script)
        self.assertNotIn('/scenarios/from-', script)


if __name__ == '__main__':
    unittest.main(verbosity=2)

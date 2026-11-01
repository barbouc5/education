"""Opt-in real Nginx/Docker DNS regression, no EduPilot data or services.

python integration/test_dev_nginx_startup.py --run
Uses an existing local Nginx-based image; never builds/pulls images. Temporary
mock AI/API serve only request URIs. No database, Runner, secrets or Robot.
"""
import argparse
import json
from pathlib import Path
import subprocess
import tempfile
import time
import unittest
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, build_opener
import uuid

ROOT = Path(__file__).resolve().parent.parent
OPTIONS = None


class NginxStartupTest(unittest.TestCase):
    def command(self, *arguments):
        result = subprocess.run(['docker', 'compose', '-p', self.project, '--env-file',
                                 str(self.directory / 'empty.env'), '-f', str(self.file), *arguments],
                                capture_output=True, text=True, timeout=120)
        if result.returncode:
            self.fail('Isolated Compose command failed: ' + result.stdout + result.stderr)
        return result.stdout

    def setUp(self):
        if not OPTIONS.run:
            self.skipTest('Opt in with --run; starts disposable isolated Nginx containers')
        self.temporary = tempfile.TemporaryDirectory(prefix='edupilot-nginx-')
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name)
        self.project = 'edupilot-nginx-smoke-' + uuid.uuid4().hex[:12]
        self.file = self.directory / 'compose.json'
        (self.directory / 'empty.env').write_text('')
        self.http = build_opener(ProxyHandler({}))

        def service(configuration, port=False, profiles=None):
            return {
                'image': OPTIONS.image, 'pull_policy': 'never',
                'volumes': [{'type': 'bind', 'source': str(configuration),
                             'target': '/etc/nginx/conf.d/default.conf', 'read_only': True}],
                'healthcheck': {'test': ['CMD', 'wget', '-q', '-O', '/dev/null', 'http://127.0.0.1/'],
                                'interval': '1s', 'timeout': '2s', 'retries': 15},
                **({'ports': [{'target': 80, 'published': '0', 'host_ip': '127.0.0.1'}]} if port else {}),
                **({'profiles': profiles} if profiles else {}),
            }

        services = {
            'web': service(ROOT / 'integration/dev-web.nginx.conf', port=True),
            'test-web': service(ROOT / 'integration/dev-test-web.nginx.conf', port=True),
        }
        for name, port in [('ai', 8082), ('api', 8080)]:
            configuration = self.directory / (name + '.conf')
            configuration.write_text('server { listen 80; listen ' + str(port) +
                                     '; location / { default_type text/plain; return 200 "$request_uri"; } }')
            services[name] = service(configuration, profiles=['backends'])
        self.file.write_text(json.dumps({'services': services}))
        # Only this randomly named temporary stack is removed; no volumes exist.
        self.addCleanup(self.command, '--profile', 'backends', 'down', '--remove-orphans')

    def get(self, url):
        try:
            with self.http.open(url, timeout=6) as response:
                return response.status, response.read().decode()
        except HTTPError as error:
            try:
                return error.code, ''
            finally:
                error.close()

    def eventually_routes(self, base, path):
        deadline = time.monotonic() + 25
        while True:
            try:
                status, body = self.get(base + path)
                if status == 200:
                    self.assertEqual(body, path, 'Path and query must reach the upstream unchanged')
                    return
            except (URLError, TimeoutError):
                pass
            if time.monotonic() >= deadline:
                self.fail('Docker DNS did not route ' + path + ' after backend startup/recreation')
            time.sleep(0.5)

    def test_cold_start_without_ai_then_routes_when_backends_appear(self):
        self.command('config', '--quiet')
        # No AI or API service exists at all: this is the reported startup hazard.
        self.command('up', '-d', '--wait', '--wait-timeout', '40')
        bases = {name: 'http://' + self.command('port', name, '80').strip()
                 for name in ['web', 'test-web']}
        for base in bases.values():
            self.assertEqual(self.get(base + '/')[0], 200)
        self.assertEqual(self.get(bases['web'] + '/api/commentaires')[0], 502)
        self.assertEqual(self.get(bases['test-web'] + '/api/test-projects')[0], 502)

        routes = [('web', '/api/commentaires?probe=cold'), ('web', '/api/eleves?probe=cold'),
                  ('test-web', '/api/test-projects?probe=cold'),
                  ('test-web', '/api/robot-scenarios?probe=cold'),
                  ('test-web', '/api/robot-executions?probe=cold')]
        self.command('--profile', 'backends', 'up', '-d', '--wait', '--wait-timeout', '40')
        for service, path in routes:
            self.eventually_routes(bases[service], path)
        # Frontends are not restarted when upstream containers are recreated.
        self.command('--profile', 'backends', 'up', '-d', '--force-recreate',
                     '--no-deps', '--wait', '--wait-timeout', '40', 'ai', 'api')
        for service, path in routes:
            self.eventually_routes(bases[service], path)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run', action='store_true')
    parser.add_argument('--image', default='edu-pilot-web:1.0', help='Existing local Nginx image')
    OPTIONS = parser.parse_args()
    unittest.main(argv=[__file__], verbosity=2)

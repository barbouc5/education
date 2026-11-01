"""One-shot Kubernetes provisioning. Only create; never apply/replace a Secret.

Runs as a short-lived bootstrap Job, never as an application pod/initContainer.
An installation marker makes loss of the original Secret a restoration error.
"""
import base64
import json
import os
import re
import secrets
import ssl
import urllib.error
import urllib.request

SECRET = 'edupilot-design-signing'
MARKER = 'edupilot-installation'
PREFIX = 'edupilot.robot.deterministic-preview.'


def validate(secret):
    try:
        data = secret['data']
        key = base64.b64decode(data[PREFIX + 'integrity-key'], validate=True)
        key_id = base64.b64decode(data[PREFIX + 'integrity-key-id'], validate=True).decode('ascii')
        if len(key) < 32 or not re.fullmatch(r'[A-Za-z0-9._-]{1,64}', key_id):
            raise ValueError()
    except (KeyError, ValueError, UnicodeError):
        raise RuntimeError('D6_SECRET_INVALID_RESTORE_REQUIRED') from None


def ensure(client, first_install=False):
    existing = client.get('secrets', SECRET)
    if existing is not None:
        validate(existing)
        # Adopt a pre-provisioned Secret without modifying its bytes. Remember its existence
        # so that a later loss cannot be mistaken for a virgin installation.
        if client.get('configmaps', MARKER) is None:
            client.create('configmaps', {'apiVersion': 'v1', 'kind': 'ConfigMap',
                'metadata': {'name': MARKER}, 'immutable': True, 'data': {'signingSecret': SECRET}})
        return 'REUSED'
    if client.get('configmaps', MARKER) is not None:
        raise RuntimeError('D6_SECRET_LOST_RESTORE_REQUIRED')
    if not first_install:
        raise RuntimeError('D6_FIRST_INSTALL_AUTHORIZATION_REQUIRED')
    # The API-server atomic create elects exactly one initializer across concurrent Jobs.
    marker = {'apiVersion': 'v1', 'kind': 'ConfigMap', 'metadata': {'name': MARKER},
              'immutable': True, 'data': {'signingSecret': SECRET}}
    if not client.create('configmaps', marker):
        existing = client.get('secrets', SECRET)
        if existing is not None:
            validate(existing)
            return 'REUSED'
        raise RuntimeError('D6_INITIALIZATION_BUSY_OR_INTERRUPTED')
    data = {PREFIX + 'integrity-key-id': 'k8s-design-hmac-v1',
            PREFIX + 'integrity-key': secrets.token_urlsafe(48)}
    secret = {'apiVersion': 'v1', 'kind': 'Secret', 'metadata': {'name': SECRET},
              'type': 'Opaque', 'data': {key: base64.b64encode(value.encode()).decode() for key, value in data.items()}}
    if not client.create('secrets', secret):
        existing = client.get('secrets', SECRET)
        if existing is None:
            raise RuntimeError('D6_INITIALIZATION_CONFLICT')
        validate(existing)
        return 'REUSED'
    return 'INITIALIZED'


class Kubernetes:
    def __init__(self):
        directory = '/var/run/secrets/kubernetes.io/serviceaccount'
        with open(directory + '/token') as stream:
            self.token = stream.read().strip()
        with open(directory + '/namespace') as stream:
            namespace = stream.read().strip()
        self.url = 'https://kubernetes.default.svc/api/v1/namespaces/' + namespace + '/'
        self.context = ssl.create_default_context(cafile=directory + '/ca.crt')

    def request(self, method, path, body=None):
        request = urllib.request.Request(self.url + path, method=method,
            data=None if body is None else json.dumps(body).encode(),
            headers={'Authorization': 'Bearer ' + self.token, 'Content-Type': 'application/json'})
        try:
            with urllib.request.urlopen(request, context=self.context, timeout=20) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            if error.code == 404 and method == 'GET':
                return None
            if error.code == 409 and method == 'POST':
                return False
            raise RuntimeError('KUBERNETES_SECRET_API_REFUSED_' + str(error.code)) from None

    def get(self, kind, name):
        return self.request('GET', kind + '/' + name)

    def create(self, kind, body):
        return self.request('POST', kind, body) is not False


if __name__ == '__main__':
    try:
        print(ensure(Kubernetes(), os.environ.get('FIRST_INSTALL') == 'true'))
    except Exception as error:
        # Never serialize response bodies, Secret data, tokens or exception request objects.
        print(str(error) if isinstance(error, RuntimeError) else 'D6_INITIALIZATION_FAILED')
        raise SystemExit(1)

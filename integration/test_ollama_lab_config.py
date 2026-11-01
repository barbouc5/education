"""Static lab contract checks. Uses Compose config only; never starts containers.

Run from any directory: python integration/test_ollama_lab_config.py
The example placeholders are used, never integration/.env.integration or real secrets.
"""
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ROOT / "docker-compose.ollama-lab.yml"
EXAMPLE = ROOT / "integration/ollama-lab.env.example"
PROJECT = "edupilot-ollama-lab"


def render(env_file=EXAMPLE, environment=None):
    if environment is None:
        environment = {key: value for key, value in os.environ.items() if not key.startswith("LAB_")}
    return subprocess.run(
        ["docker", "compose", "-p", PROJECT, "--env-file", str(env_file),
         "-f", str(COMPOSE), "config", "--format", "json"],
        cwd=ROOT, env=environment, capture_output=True, text=True, check=False,
    )


class OllamaLabConfigurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        result = render()
        if result.returncode:
            raise RuntimeError("Compose config failed; no service has been started")
        cls.config = json.loads(result.stdout)
        cls.services = cls.config["services"]
        cls.ai = cls.services["ai"]["environment"]

    def test_only_the_three_requested_services_exist(self):
        self.assertEqual(self.config["name"], PROJECT)
        self.assertEqual(set(self.services), {"postgres", "ai", "test-web"})

    def test_images_are_reused_without_build_or_automatic_pull(self):
        for service in self.services.values():
            self.assertNotIn("build", service)
            self.assertEqual(service["pull_policy"], "never")
            self.assertTrue(service.get("image"))

    def test_database_has_no_host_port(self):
        self.assertFalse(self.services["postgres"].get("ports"))

    def test_application_ports_are_fixed_and_loopback_only(self):
        for name, host_port, target in [("ai", 18084, 8082), ("test-web", 14302, 80)]:
            ports = self.services[name]["ports"]
            self.assertEqual(len(ports), 1)
            self.assertEqual((ports[0]["host_ip"], str(ports[0]["published"]), ports[0]["target"]),
                             ("127.0.0.1", str(host_port), target))

    def test_ports_do_not_collide_with_other_checked_in_compose_files(self):
        for path in ROOT.glob("docker-compose*.yml"):
            if path != COMPOSE:
                self.assertIsNone(re.search(r"127\.0\.0\.1:(14302|18084):", path.read_text(encoding="utf-8-sig")), path.name)

    def test_ports_are_bindable_in_the_current_host_namespace(self):
        # This is not a Windows/Docker Desktop port availability guarantee.
        for port in [14302, 18084]:
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
                try:
                    probe.bind(("127.0.0.1", port))
                except OSError:
                    self.fail(f"Loopback port {port} unavailable here; no process was stopped")

    def test_volumes_and_networks_are_project_scoped_and_not_external(self):
        self.assertEqual(set(self.config["volumes"]), {"postgres_data", "suites"})
        self.assertEqual(set(self.config["networks"]), {"lab"})
        for kind in ["volumes", "networks"]:
            for key, resource in self.config[kind].items():
                self.assertFalse(resource.get("external", False))
                self.assertEqual(resource["name"], PROJECT + "_" + key)
        for service in self.services.values():
            self.assertEqual(set(service["networks"]), {"lab"})
            for mount in service.get("volumes", []):
                self.assertEqual(mount["type"], "volume")
                self.assertIn(mount["source"], self.config["volumes"])

    def test_no_privileged_host_network_or_docker_socket(self):
        for service in self.services.values():
            self.assertFalse(service.get("privileged", False))
            self.assertNotIn("network_mode", service)
            self.assertNotIn("container_name", service)
            self.assertNotIn("volumes_from", service)
            self.assertNotIn("/var/run/docker.sock", json.dumps(service))

    def test_database_url_and_credentials_target_only_the_lab(self):
        db = self.services["postgres"]["environment"]
        self.assertEqual(self.ai["SPRING_DATASOURCE_URL"],
                         "jdbc:postgresql://postgres:5432/edupilot_ollama_lab?currentSchema=edupilot_test")
        self.assertEqual(db["POSTGRES_DB"], "edupilot_ollama_lab")
        self.assertEqual(db["POSTGRES_USER"], self.ai["SPRING_DATASOURCE_USERNAME"])
        self.assertTrue(db["POSTGRES_PASSWORD"] == self.ai["SPRING_DATASOURCE_PASSWORD"])
        self.assertTrue(self.ai["EDUPILOT_ADMIN_TOKEN"])
        self.assertGreaterEqual(len(self.ai["DETERMINISTIC_PREVIEW_INTEGRITY_KEY"]), 32)

    def test_ollama_url_model_capture_and_rag_are_explicit(self):
        self.assertEqual(self.ai["OLLAMA_API_URL"], "http://host.docker.internal:11434/api/generate")
        self.assertEqual(self.ai["OLLAMA_MODEL"], "gemma2:2b")
        self.assertEqual(self.ai["OLLAMA_DIAGNOSTIC_CAPTURE_FILE"], "")
        self.assertEqual(self.ai["BUSINESS_RAG_ENABLED"], "false")
        self.assertIn("host.docker.internal=host-gateway",
                      [entry.replace(":", "=", 1) for entry in self.services["ai"]["extra_hosts"]])

    def test_local_identity_and_permission_ceiling_are_lab_specific(self):
        self.assertEqual(self.ai["SPRING_PROFILES_ACTIVE"], "local")
        self.assertEqual(self.ai["EDUPILOT_SECURITY_LOCAL_MOCK_ACTOR_ID"], "00000000-0000-0000-0000-0000000000a2")
        self.assertEqual(self.ai["EDUPILOT_SECURITY_LOCAL_MOCK_PERMISSIONS"], "PROJECT_ACCESS,CREATE_DRAFT")
        self.assertEqual(self.ai["EDUPILOT_SECURITY_LOCAL_MOCK_ENABLED"], "true")
        self.assertEqual(self.ai["EDUPILOT_SECURITY_LOCAL_MOCK_CREATOR_PROJECT_GRANTS_ENABLED"], "true")

    def test_runner_and_bootstrap_are_not_enabled(self):
        self.assertEqual(self.ai["ROBOT_RUNNER_URL"], "http://127.0.0.1:9")
        self.assertEqual(self.ai["ROBOT_RUNNER_TOKEN"], "")
        self.assertEqual(self.ai["EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED"], "false")
        self.assertEqual(set(self.services["ai"]["depends_on"]), {"postgres"})
        self.assertEqual(self.services["ai"]["depends_on"]["postgres"]["condition"], "service_healthy")

    def test_only_a_lab_public_key_is_mounted(self):
        self.assertEqual(set(self.config["secrets"]), {"lab_v4_public_key"})
        actual = Path(self.config["secrets"]["lab_v4_public_key"]["file"]).resolve()
        self.assertEqual(actual, ROOT / ".edupilot-secrets/ollama-lab/runner-ed25519-public.der")
        self.assertEqual(self.services["ai"]["secrets"][0]["target"], "runner-ed25519-public.der")
        self.assertEqual(self.ai["ROBOT_CERTIFICATION_RUNNER_ID"], "edupilot-ollama-lab-runner")
        self.assertEqual(self.ai["ROBOT_CERTIFICATION_KEY_ID"], "ollama-lab-ed25519-v1")

    def test_angular_proxy_is_compatible_without_any_override(self):
        nginx = (ROOT / "EduPilot-test-web/nginx.conf").read_text()
        self.assertEqual(nginx.count("proxy_pass http://ai:8082;"), 4)
        for route in ["/api/robot-scenarios", "/api/robot-executions",
                      "/api/test-projects", "/api/security/"]:
            self.assertIn("location " + route + " {", nginx)
        self.assertFalse(self.services["test-web"].get("volumes"))

    def test_missing_lab_secrets_fail_interpolation(self):
        environment = {key: value for key, value in os.environ.items() if not key.startswith("LAB_")}
        for key in ["LAB_POSTGRES_PASSWORD", "LAB_ADMIN_TOKEN", "LAB_DESIGN_INTEGRITY_KEY"]:
            supplied = dict(environment, LAB_POSTGRES_PASSWORD="test-only", LAB_ADMIN_TOKEN="test-only",
                            LAB_DESIGN_INTEGRITY_KEY="test-only-not-a-real-key-32-characters")
            supplied.pop(key)
            with tempfile.TemporaryDirectory() as directory:
                env_file = Path(directory) / "empty.env"
                env_file.write_text("")
                result = render(env_file, supplied)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(key, result.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)

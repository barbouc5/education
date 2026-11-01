"""Static Runner overlay checks: example env only; no container or certification call."""
import json
import os
from pathlib import Path
import subprocess
import unittest
from test_ollama_lab_config import ROOT, PROJECT, render

OVERLAY = ROOT / "docker-compose.ollama-lab.runner.yml"
DIGEST = "sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f"


def merged(include_token=True):
    args = ["docker", "compose", "-p", PROJECT, "--env-file", "integration/ollama-lab.env.example"]
    if include_token:
        args += ["--env-file", "integration/ollama-lab.runner.env.example"]
    args += ["-f", "docker-compose.ollama-lab.yml", "-f", str(OVERLAY), "config", "--format", "json"]
    environment = {k: v for k, v in os.environ.items() if not k.startswith("LAB_")}
    return subprocess.run(args, cwd=ROOT, env=environment, capture_output=True, text=True)


class OllamaLabRunnerConfigurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base, overlay = render(), merged()
        if base.returncode or overlay.returncode:
            raise RuntimeError("Static Compose rendering failed; no service started")
        cls.base = json.loads(base.stdout)
        cls.config = json.loads(overlay.stdout)
        cls.services = cls.config["services"]
        cls.runner = cls.services["robot-runner"]
        cls.env = cls.runner["environment"]
        cls.ai = cls.services["ai"]["environment"]

    def test_four_services_only_and_other_services_unchanged(self):
        self.assertEqual(set(self.services), {"postgres", "ai", "test-web", "robot-runner"})
        for name in ["postgres", "test-web"]:
            self.assertEqual(self.services[name], self.base["services"][name])

    def test_ai_changes_are_limited_to_bootstrap(self):
        expected = {"EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED", "EDUPILOT_LOCAL_CATALOG_PREPARATION_DEMO_PROJECT_ID",
                    "ROBOT_RUNNER_URL", "ROBOT_RUNNER_TOKEN", "ROBOT_RUNNER_READ_TIMEOUT"}
        before = self.base["services"]["ai"]["environment"]
        changed = {key for key in set(before) | set(self.ai) if before.get(key) != self.ai.get(key)}
        self.assertEqual(changed, expected)
        for key, value in self.base["services"]["ai"].items():
            if key not in {"environment", "depends_on"}:
                self.assertEqual(self.services["ai"][key], value)
        self.assertEqual(set(self.services["ai"]["depends_on"]), {"postgres", "robot-runner"})
        self.assertEqual(self.ai["EDUPILOT_LOCAL_CATALOG_PREPARATION_DEMO_PROJECT_ID"],
                         "00000000-0000-0000-0000-000000000001")
        self.assertEqual(self.ai["EDUPILOT_SECURITY_LOCAL_MOCK_PERMISSIONS"], "PROJECT_ACCESS,CREATE_DRAFT")

    def test_base_stays_in_normal_mode(self):
        env = self.base["services"]["ai"]["environment"]
        self.assertEqual(env["EDUPILOT_LOCAL_CATALOG_PREPARATION_ENABLED"], "false")
        self.assertEqual(env["ROBOT_RUNNER_URL"], "http://127.0.0.1:9")
        self.assertEqual(env["ROBOT_RUNNER_TOKEN"], "")
        self.assertNotIn("robot-runner", self.base["services"])

    def test_scoped_resources_and_only_lab_network(self):
        self.assertEqual(self.config["name"], PROJECT)
        self.assertEqual(set(self.config["networks"]), {"lab"})
        self.assertEqual(set(self.config["volumes"]), {"postgres_data", "suites", "runner_resources", "runner_results"})
        for kind in ["volumes", "networks"]:
            for key, resource in self.config[kind].items():
                self.assertFalse(resource.get("external", False))
                self.assertEqual(resource["name"], PROJECT + "_" + key)
        for service in self.services.values():
            self.assertEqual(set(service["networks"]), {"lab"})
            self.assertNotIn("network_mode", service)
            self.assertNotIn("volumes_from", service)

    def test_docker_volume_names_match_actual_compose_resources(self):
        for variable, key in [("ROBOT_SUITES_VOLUME", "suites"), ("ROBOT_RESOURCES_VOLUME", "runner_resources"),
                              ("ROBOT_RESULTS_VOLUME", "runner_results")]:
            self.assertEqual(self.env[variable], self.config["volumes"][key]["name"])
        self.assertEqual(self.env["ROBOT_DOCKER_NETWORK"], self.config["networks"]["lab"]["name"])

    def test_no_p37_mounts_networks_or_secrets(self):
        for name, secret in self.config["secrets"].items():
            path = Path(secret["file"]).resolve()
            self.assertTrue(path.is_relative_to(ROOT / ".edupilot-secrets/ollama-lab"), name)
        for mount in self.runner["volumes"]:
            if mount["type"] == "volume":
                self.assertIn(mount["source"], {"suites", "runner_resources", "runner_results"})
        # Image tags may refer to built p37 artifacts; runtime references must never do so.
        runtime = {k: v for k, v in self.runner.items() if k != "image"}
        self.assertNotIn("p37", json.dumps(runtime).lower())

    def test_only_read_only_seed_binds_and_required_socket(self):
        binds = {m["target"]: m for m in self.runner["volumes"] if m["type"] == "bind"}
        self.assertEqual(set(binds), {"/seed/resources", "/seed/tests", "/var/run/docker.sock"})
        for target, source in [("/seed/resources", "resources"), ("/seed/tests", "tests")]:
            self.assertTrue(binds[target]["read_only"])
            self.assertEqual(Path(binds[target]["source"]), ROOT / "EduPilot-web/e2e" / source)
        for mount in binds.values():
            self.assertFalse(mount.get("bind", {}).get("create_host_path", False))
        self.assertEqual(binds["/var/run/docker.sock"]["source"], "/var/run/docker.sock")

    def test_private_key_is_only_mounted_on_runner(self):
        self.assertEqual(set(self.config["secrets"]), {"lab_v4_public_key", "lab_v4_private_key"})
        secret = self.config["secrets"]["lab_v4_private_key"]
        self.assertEqual(Path(secret["file"]), ROOT / ".edupilot-secrets/ollama-lab/integration/runner-ed25519-private.der")
        self.assertEqual(len(self.runner["secrets"]), 1)
        self.assertEqual(self.runner["secrets"][0]["source"], "lab_v4_private_key")
        self.assertEqual(self.runner["secrets"][0]["target"], "runner-ed25519-private.der")
        self.assertIn(self.runner["secrets"][0]["mode"], ["0400", 0o400])
        for name in ["ai", "postgres", "test-web"]:
            self.assertNotIn("lab_v4_private_key", json.dumps(self.services[name]))
        # Compose file-backed secrets are read-only; mode enforcement depends on platform.

    def test_identity_key_and_digest_match_backend(self):
        for runner, ai in [("ROBOT_RUNNER_ID", "ROBOT_CERTIFICATION_RUNNER_ID"),
                           ("ROBOT_RUNNER_SIGNING_KEY_ID", "ROBOT_CERTIFICATION_KEY_ID"),
                           ("ROBOT_RUNNER_IMAGE_DIGEST", "ROBOT_CERTIFICATION_IMAGE_DIGEST")]:
            self.assertEqual(self.env[runner], self.ai[ai])
        self.assertEqual(self.env["ROBOT_RUNNER_IMAGE_DIGEST"], DIGEST)
        self.assertEqual(self.env["ROBOT_RUNNER_IMAGE"], "edupilot-robot-framework@" + DIGEST)
        self.assertEqual(self.env["ROBOT_CERTIFICATION_TTL"], "15m")

    def test_runner_token_required_shared_only_with_ai(self):
        self.assertTrue(self.env["ROBOT_RUNNER_TOKEN"])
        self.assertEqual(self.env["ROBOT_RUNNER_TOKEN"], self.ai["ROBOT_RUNNER_TOKEN"])
        self.assertNotEqual(self.env["ROBOT_RUNNER_TOKEN"], self.ai["EDUPILOT_ADMIN_TOKEN"])
        result = merged(include_token=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("LAB_RUNNER_TOKEN", result.stderr)

    def test_runner_is_not_published_or_automatically_built(self):
        self.assertFalse(self.runner.get("ports"))
        self.assertFalse(self.runner.get("privileged", False))
        self.assertNotIn("build", self.runner)
        self.assertEqual(self.runner["pull_policy"], "never")
        self.assertEqual(self.runner["restart"], "no")
        self.assertEqual(self.runner["hostname"], "edupilot-ollama-lab-runner")
        self.assertIn("no-new-privileges:true", self.runner["security_opt"])
        self.assertEqual(self.ai["ROBOT_RUNNER_URL"], "http://robot-runner:8090")
        self.assertEqual(self.ai["ROBOT_RUNNER_READ_TIMEOUT"], "90s")

    def test_seed_keyword_contracts_exist_without_running_robot(self):
        resource = (ROOT / "EduPilot-web/e2e/resources/common.robot").read_text(encoding="utf-8")
        for name in ["Ouvrir le navigateur", "Fermer le navigateur avec diagnostic", "Aller a la page EduPilot",
                     "Verifier le shell EduPilot", "Verifier le titre de page"]:
            self.assertIn("\n" + name + "\n", resource)
        self.assertIn("[Arguments]    ${path}", resource)
        self.assertIn("[Arguments]    ${title}", resource)
        dockerfile = (ROOT / "EduPilot-web/e2e/Dockerfile.robot").read_text()
        self.assertIn("marketsquare/robotframework-browser:18.9.1", dockerfile)
        self.assertIn("verify_robot_resources.py /opt/edupilot/verify_robot_resources.py", dockerfile)


if __name__ == "__main__":
    unittest.main(verbosity=2)

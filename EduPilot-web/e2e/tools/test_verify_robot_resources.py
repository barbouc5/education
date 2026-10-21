"""Run inside the Robot image: python -m unittest tools/test_verify_robot_resources.py."""
import importlib.util
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from io import BytesIO, StringIO
from pathlib import Path

SCRIPT = Path(__file__).with_name("verify_robot_resources.py")
SPEC = importlib.util.spec_from_file_location("verify", SCRIPT)
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)

class VerificationScriptTest(unittest.TestCase):
    def run_manifest(self, files, manifest):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for name, content in files.items():
                target = root / name; target.parent.mkdir(parents=True, exist_ok=True); target.write_text(content, encoding="utf-8")
            old_root, old_stdin = VERIFY.ROOT, VERIFY.sys.stdin
            try:
                VERIFY.ROOT = root
                VERIFY.sys.stdin = type("Input", (), {"buffer": BytesIO(json.dumps(manifest).encode("utf-8"))})()
                output = StringIO()
                with redirect_stdout(output): VERIFY.main()
                return json.loads(output.getvalue())
            finally: VERIFY.ROOT, VERIFY.sys.stdin = old_root, old_stdin

    def manifest(self, keywords): return {"resources":[{"relativePath":"common.robot"}],"keywords":keywords}
    def test_historical_keywords_pass(self):
        common = "*** Settings ***\nLibrary    Browser\n*** Keywords ***\nAller a la page EduPilot\n    [Arguments]    ${path}\nVerifier le shell EduPilot\nVerifier le titre de page\n    [Arguments]    ${title}\n"
        report = self.run_manifest({"common.robot": common}, self.manifest([
            {"name":"Aller a la page EduPilot","arguments":[{"name":"path"}]}, {"name":"Verifier le shell EduPilot","arguments":[]}, {"name":"Verifier le titre de page","arguments":[{"name":"title"}]}]))
        self.assertTrue(report["valid"])
    def test_missing_keyword_is_explicit(self):
        report = self.run_manifest({"common.robot":"*** Keywords ***\nExisting\n"}, self.manifest([{"name":"aller à la page des cours","arguments":[{"name":"cours"}]}]))
        self.assertIn("KEYWORD_NOT_FOUND", [item["code"] for item in report["errors"]])
    def test_signature_and_library_are_rejected(self):
        resource = "*** Settings ***\nLibrary    OperatingSystem\n*** Keywords ***\nExisting\n    [Arguments]    ${other}\n"
        report = self.run_manifest({"common.robot":resource}, self.manifest([{"name":"Existing","arguments":[{"name":"path"}]}]))
        self.assertEqual(["KEYWORD_SIGNATURE_MISMATCH", "LIBRARY_NOT_ALLOWED"], [item["code"] for item in report["errors"]])
    def test_forbidden_path_is_rejected(self):
        report = self.run_manifest({}, {"resources":[{"relativePath":"../secret.robot"}],"keywords":[{"name":"Nope","arguments":[]}]})
        self.assertIn("RESOURCE_PATH_FORBIDDEN", [item["code"] for item in report["errors"]])

    def test_cyclic_imports_are_rejected(self):
        first = "*** Settings ***\nResource    second.robot\n*** Keywords ***\nFirst\n"
        second = "*** Settings ***\nResource    common.robot\n*** Keywords ***\nSecond\n"
        report = self.run_manifest({"common.robot":first, "second.robot":second}, self.manifest([{"name":"First","arguments":[]}]))
        self.assertIn("IMPORT_CYCLE", [item["code"] for item in report["errors"]])

if __name__ == "__main__": unittest.main()

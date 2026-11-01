"""Static regression guards only; these do not execute Windows ACL APIs."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class SecretAclContractTest(unittest.TestCase):
    def test_dacl_only_persistence_and_readback(self):
        module = (ROOT / 'integration/EduPilot.Secrets.psm1').read_text()
        method = module.split('function Protect-ITDirectory', 1)[1].split('function Write-ITNewSecretFile', 1)[0]
        self.assertNotIn('Set-Acl -', method)
        self.assertNotIn('.SetOwner(', method)
        self.assertNotIn('::Audit', method)
        self.assertNotIn('::All', method)
        self.assertIn('$directory.SetAccessControl($acl)', method)
        self.assertIn('[IO.FileSystemAclExtensions]::SetAccessControl($directory, $acl)', method)
        self.assertIn('AccessControlSections]::Access', method)
        self.assertIn('AreAccessRulesProtected', method)
        self.assertIn('SECRET_DIRECTORY_DACL_FAILED', method)
        self.assertNotIn('SilentlyContinue', method)

    def test_first_hmac_install_uses_the_same_dacl_helper(self):
        script = (ROOT / 'integration/Initialize-ITDesignKey.ps1').read_text()
        self.assertIn('EduPilot.Secrets.psm1', script)
        self.assertIn('Protect-ITDirectory $Directory', script)
        self.assertNotIn('Set-Acl', script)
        self.assertNotIn('SetOwner', script)
        self.assertIn('[IO.FileMode]::CreateNew', script)

    def test_native_suite_requires_windows_51_non_elevated_and_covers_lifecycle(self):
        test = (ROOT / 'integration/Test-EduPilotWindowsSecrets.ps1').read_text()
        for guard in ("$env:OS -ne 'Windows_NT'", "$PSVersionTable.PSEdition -ne 'Desktop'",
                      '$PSVersionTable.PSVersion.Major -ne 5', '$PSVersionTable.PSVersion.Minor -ne 1',
                      'WindowsBuiltInRole]::Administrator'):
            self.assertIn(guard, test)
        for check in ('Test-EduPilotOperations.ps1', 'Test-EduPilotLifecycle.ps1',
                      'Assert-PrivateAcl $key $false', 'Get-FileHash', 'Owner,Group'):
            self.assertIn(check, test)


if __name__ == '__main__':
    unittest.main(verbosity=2)

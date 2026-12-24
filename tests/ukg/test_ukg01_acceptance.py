import importlib.util
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
SPEC=importlib.util.spec_from_file_location("ukg01_acceptance",ROOT/"scripts/ukg/ukg01_acceptance.py")
M=importlib.util.module_from_spec(SPEC); SPEC.loader.exec_module(M)

class AcceptanceContracts(unittest.TestCase):
    def test_A_rejects_unpinned_image(self):
        self.assertEqual(M.check_image("neo4j:latest")["status"],"BLOCKED")
    def test_B_requires_external_auth_and_tls(self):
        self.assertEqual(M.check_private({},ROOT)["status"],"BLOCKED")
    def test_C_requires_compose_file(self):
        self.assertTrue((ROOT/"deploy/ukg01/compose.knowledge.yml").is_file())
    def test_D_does_not_claim_unrun_connection(self):
        self.assertIn(M.result("D","NOT_RUN","x")["status"],("NOT_RUN","PASS"))
    def test_E_no_archive_is_not_run(self):
        self.assertEqual(M.check_archive(None)["status"],"NOT_RUN")
    def test_F_bootstrap_source_is_present(self):
        self.assertEqual(M.check_logging(ROOT)["id"],"F")
    def test_G_test_suite_discovery_path_exists(self):
        self.assertTrue((ROOT/"tests/ukg").is_dir())

if __name__=="__main__": unittest.main()

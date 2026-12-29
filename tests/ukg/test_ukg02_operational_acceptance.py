import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts" / "ukg"))
import ukg02_operational_acceptance as acceptance
import ukg02_guard as guard


class OperationalAcceptanceTests(unittest.TestCase):
    def test_namespace_is_unique_and_never_production(self):
        a = acceptance.names("a" * 32)
        b = acceptance.names("b" * 32)
        self.assertTrue(set(a).isdisjoint(b))
        self.assertTrue(set(a).isdisjoint((acceptance.BASE_GRAPH, acceptance.BASE_PROXY)))
        with self.assertRaises(RuntimeError):
            acceptance.names("production")

    def test_identity_change_and_stale_report_fail_closed(self):
        baseline = dict(graph_container_id="g", proxy_container_id="p", graph_volume="v",
                        tls_peer_sha256="t", image="i", timestamp="1")
        after = dict(baseline, timestamp="2")
        acceptance.same_identity(baseline, after)
        for key in baseline:
            with self.subTest(key=key), self.assertRaises(RuntimeError):
                acceptance.same_identity(baseline, dict(after, **{key: baseline[key] if key == "timestamp" else "changed"}))

    def test_process_contention_is_specific(self):
        self.assertTrue(issubclass(guard.LockBusy, RuntimeError))
        self.assertNotEqual(guard.LockBusy, RuntimeError)

    def test_missing_operational_gate_never_go(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "report.json"
            with patch.object(acceptance, "isolated", side_effect=RuntimeError("test denial")):
                self.assertEqual(2, acceptance.acceptance(Path(tmp), out))
            import json
            report = json.loads(out.read_text())
            self.assertEqual("NO_GO", report["gate"])
            self.assertEqual("FAIL", report["checks"]["isolated_fresh_provisioning"])
            self.assertTrue(all(x == "NOT_RUN" for key, x in report["checks"].items()
                                if key != "isolated_fresh_provisioning"))
            self.assertEqual("test denial", report["errors"][0]["message"])

    def test_cleanup_refuses_wrong_scope_before_mutation(self):
        with patch.object(acceptance, "check_pinned"), patch.object(acceptance, "docker_raw") as docker:
            with self.assertRaises(RuntimeError):
                acceptance.cleanup({}, Path("unused"), "a" * 32)
            docker.assert_not_called()


if __name__ == "__main__":
    unittest.main()

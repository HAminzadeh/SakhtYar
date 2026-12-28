import importlib.util
from pathlib import Path
import unittest

SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "ukg" / "ukg02_local_reconcile.py"
SPEC = importlib.util.spec_from_file_location("ukg02_local_reconcile", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(MODULE)


class RecoveryPolicyTests(unittest.TestCase):
    def info(self, state, health=None):
        value = {"State": {"Status": state}}
        if health is not None:
            value["State"]["Health"] = {"Status": health}
        return value

    def test_healthy_container_is_reused_without_restart(self):
        self.assertEqual("none", MODULE.recovery_action(self.info("running", "healthy")))

    def test_stopped_container_is_started_not_recreated(self):
        self.assertEqual("start", MODULE.recovery_action(self.info("exited", "unhealthy")))

    def test_unhealthy_running_container_is_restarted_once(self):
        self.assertEqual("restart", MODULE.recovery_action(self.info("running", "unhealthy")))

    def test_starting_container_is_waited_on(self):
        self.assertEqual("wait", MODULE.recovery_action(self.info("running", "starting")))

    def test_paused_container_is_unpaused(self):
        self.assertEqual("unpause", MODULE.recovery_action(self.info("paused", "healthy")))

    def test_unknown_state_fails_closed(self):
        self.assertEqual("block", MODULE.recovery_action(self.info("dead", "unhealthy")))


if __name__ == "__main__":
    unittest.main()
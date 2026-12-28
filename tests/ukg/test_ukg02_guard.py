import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts" / "ukg"))
import ukg02_guard as guard


class GuardTests(unittest.TestCase):
    def configure(self, docker, *, volume=b"", graph=b"", proxy=b"", networks=b""):
        def response(env, *args):
            if args[:2] == ("volume", "ls"):
                return volume
            if args and args[0] == "ps":
                joined = " ".join(str(x) for x in args)
                if guard.graph.PROJECT in joined:
                    return graph
                if guard.proxy.PROJECT in joined:
                    return proxy
            if args[:2] == ("network", "ls"):
                return networks
            raise AssertionError(args)
        docker.side_effect = response

    @patch.object(guard.runtime, "port_free")
    @patch.object(guard.runtime, "docker")
    def test_empty_slot_passes_all_graph_and_proxy_checks(self, docker, port_free):
        self.configure(docker)
        guard.check_fresh({})
        self.assertEqual(4, docker.call_count)
        port_free.assert_called_once_with()

    @patch.object(guard.runtime, "docker")
    def test_existing_graph_volume_fails_closed(self, docker):
        self.configure(docker, volume=(guard.runtime.VOLUME + "\n").encode())
        with self.assertRaises(RuntimeError):
            guard.check_fresh({})

    @patch.object(guard.runtime, "docker")
    def test_existing_graph_container_fails_closed(self, docker):
        self.configure(docker, graph=b"graph-container")
        with self.assertRaises(RuntimeError):
            guard.check_fresh({})

    @patch.object(guard.runtime, "docker")
    def test_existing_proxy_container_fails_closed(self, docker):
        self.configure(docker, proxy=b"proxy-container")
        with self.assertRaises(RuntimeError):
            guard.check_fresh({})

    @patch.object(guard.runtime, "docker")
    def test_existing_graph_network_fails_closed(self, docker):
        self.configure(docker, networks=(guard.runtime.NETWORK + "\n").encode())
        with self.assertRaises(RuntimeError):
            guard.check_fresh({})

    @patch.object(guard.runtime, "docker")
    def test_existing_proxy_access_network_fails_closed(self, docker):
        self.configure(docker, networks=(guard.proxy.ACCESS + "\n").encode())
        with self.assertRaises(RuntimeError):
            guard.check_fresh({})

    @patch.object(guard.runtime, "port_free", side_effect=RuntimeError("occupied"))
    @patch.object(guard.runtime, "docker")
    def test_host_port_conflict_fails_before_provisioning(self, docker, port_free):
        self.configure(docker)
        with self.assertRaises(RuntimeError):
            guard.check_fresh({})
        port_free.assert_called_once_with()

    def test_lock_is_project_scoped_not_private_path_scoped(self):
        with tempfile.TemporaryDirectory() as tmp:
            a = Path(tmp) / "private-a"
            b = Path(tmp) / "private-b"
            self.assertEqual(guard.lock_path(a), guard.lock_path(b))


if __name__ == "__main__":
    unittest.main(verbosity=2)

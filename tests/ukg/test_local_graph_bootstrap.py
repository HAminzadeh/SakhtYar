import importlib.util
import json
from types import SimpleNamespace
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('graph', Path(__file__).resolve().parents[2] / 'scripts/ukg/local_graph_bootstrap.py')
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

class GraphBootstrapTests(unittest.TestCase):
    def test_exact_loopback_bolt_binding(self):
        def info(bindings):
            return {'HostConfig': {'PortBindings': bindings}}
        good = {'7687/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '17687'}]}
        self.assertTrue(m.has_expected_loopback_bolt_binding(info(good)))
        for bad in (None, {}, {'7687/tcp': []},
                    {'7687/tcp': [{'HostIp': '0.0.0.0', 'HostPort': '17687'}]},
                    {'7687/tcp': [{'HostIp': '::', 'HostPort': '17687'}]},
                    {'7687/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '7687'}]},
                    {'7687/tcp': [{'HostIp': '', 'HostPort': '17687'}]},
                    {**good, '7474/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '7474'}]},
                    {'7687/tcp': good['7687/tcp'] * 2}):
            with self.subTest(bindings=bad):
                self.assertFalse(m.has_expected_loopback_bolt_binding(info(bad)))
        self.assertFalse(m.has_expected_loopback_bolt_binding({}))

    def test_bootstrap_checks_both_container_inspections(self):
        net = m.PROJECT + "_knowledge_private"
        good = {'Image': 'approved-id', 'Config': {'Labels': {
            'com.docker.compose.project': m.PROJECT}},
            'HostConfig': {'NetworkMode': net, 'PortBindings': {
                '7687/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '17687'}]}},
            'NetworkSettings': {'Networks': {net: {}}, 'Ports': {'7687/tcp': []}}}
        bad = {**good, 'NetworkSettings': {'Networks': {net: {}}, 'Ports': {
            '7687/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '17687'}]}}}
        for before, after, expect_up, expect_probe in (
                (good, good, True, True), (bad, good, False, False),
                (good, bad, True, False)):
            with self.subTest(before=before, after=after):
                replies = iter([before, after])
                def fake_run(args, *a, **kw):
                    if args[:2] == ['docker', 'inspect']:
                        return SimpleNamespace(stdout=json.dumps([next(replies)]).encode())
                    if 'ps' in args:
                        return SimpleNamespace(stdout=b'cid')
                    return SimpleNamespace(stdout=b'')
                with patch.object(m, 'settings', return_value={'UKG01_NEO4J_IMAGE': 'approved'}), \
                     patch.object(m, 'verify_local_context'), \
                     patch.object(m, 'ensure_image', return_value='approved-id'), \
                     patch.object(m, 'run', side_effect=fake_run) as run, \
                     patch.object(m, 'authenticated_probe', return_value='OK') as probe:
                    if expect_probe:
                        self.assertEqual(m.bootstrap(Path('.'), {}), 'OK')
                    else:
                        with self.assertRaises(ValueError):
                            m.bootstrap(Path('.'), {})
                    self.assertEqual(any('up' in c.args[0] for c in run.call_args_list), expect_up)
                    self.assertEqual(probe.called, expect_probe)

    def test_unpinned_image_rejected(self):
        with self.assertRaises(ValueError):
            m.settings(Path.cwd(), {'UKG01_NEO4J_IMAGE': 'neo4j:latest'})

    def test_repository_secret_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d).resolve()
            p = root / 'secret'
            p.write_text('test')
            with self.assertRaises(ValueError):
                m.approved_path(str(p), root)

    def test_wrong_archive_container_rejected(self):
        with patch.object(m, 'run') as run:
            with self.assertRaises(ValueError):
                m.archive_check('unused', 'other')
            run.assert_not_called()

    def test_archive_probe_uses_no_database_target(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'dump'
            p.write_bytes(b'fake')
            with patch.object(m, 'run') as run:
                run.return_value.stdout = b'TOC Entries: 5'
                self.assertIn('RESTORE_UNVERIFIED', m.archive_check(p, 'sakhtyar-local-db-1'))
                self.assertEqual(run.call_args.args[0][-2:], ['pg_restore', '--list'])

    def test_generated_secret_is_stable(self):
        with tempfile.TemporaryDirectory() as d:
            directory = Path(d).resolve()
            root = directory / 'repo'
            root.mkdir()
            private = directory / 'private'
            private.mkdir(mode=0o700)
            p = Path(m.provision_auth(private, root))
            before = p.read_bytes()
            self.assertEqual(p, Path(m.provision_auth(private, root)))
            self.assertEqual(before, p.read_bytes())
            self.assertGreater(len(before), 40)

    def test_private_directory_inside_repo_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d).resolve()
            with self.assertRaises(ValueError):
                m.provision_auth(root, root)

    def test_cache_hash(self):
        from graph_image_cache import digest
        import hashlib
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'archive'
            p.write_bytes(b'example')
            self.assertEqual(digest(p), hashlib.sha256(b'example').hexdigest())

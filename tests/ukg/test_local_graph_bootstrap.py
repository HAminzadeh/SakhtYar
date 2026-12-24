import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('graph', Path(__file__).resolve().parents[2] / 'scripts/ukg/local_graph_bootstrap.py')
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

class GraphBootstrapTests(unittest.TestCase):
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

import importlib.util, json, tempfile, unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
SPEC=importlib.util.spec_from_file_location("ukg01_auto",ROOT/"scripts/ukg/ukg01_auto.py")
M=importlib.util.module_from_spec(SPEC); SPEC.loader.exec_module(M)
class AutoBootstrapTests(unittest.TestCase):
    def test_digest_placeholder_is_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"images.json"; p.write_text(json.dumps({"neo4j_image":"neo4j:latest"}))
            with self.assertRaises(RuntimeError): M.load_config(p)
    def test_invalid_digest_is_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"images.json"; p.write_text(json.dumps({"neo4j_image":"neo4j:5.26@sha256:abc"}))
            with self.assertRaises(RuntimeError): M.load_config(p)
    def test_valid_digest_shape_accepted(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"images.json"; p.write_text(json.dumps({"neo4j_image":"neo4j:5.26.0-community@sha256:"+"a"*64}))
            self.assertTrue(M.load_config(p).endswith("a"*64))
    def test_tls_existing_pair_reused_without_overwrite(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d); (p/"private.key").write_text("key"); (p/"public.crt").write_text("cert")
            self.assertEqual(M.ensure_tls(p,"openssl"),"EXISTING_TLS_REUSED")
            self.assertEqual((p/"private.key").read_text(),"key")
    def test_tls_partial_pair_refused(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d); (p/"private.key").write_text("key")
            with self.assertRaises(RuntimeError): M.ensure_tls(p,"openssl")
if __name__=="__main__": unittest.main()

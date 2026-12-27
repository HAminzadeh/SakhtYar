import copy
import hashlib
import importlib.util
import json
import tempfile
import unittest
import uuid
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("ukg01", ROOT / "scripts/ukg/ukg01.py")
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

NOW = datetime(2026, 12, 22, tzinfo=timezone.utc)
def uid():
    return str(uuid.uuid4())

def rows():
    return [{"scope": scope, "engine": engine, "instance": scope.lower()+"-"+engine,
             "network": scope.lower()+"-"+engine+"-network", "credentialRef": scope+"_"+engine.upper()+"_SECRET",
             "database": scope.lower()+"-database", "principal": scope.lower()+"-principal"}
            for scope, engine in [("REAL","postgres"),("TEST","postgres"),("TEST","neo4j"),
                                  ("KNOWLEDGE","neo4j"),("DEVELOPMENT","artifact")]]

def artifact():
    d = {k:uid() for k in ("taskId","workerId","artifactId","ownerId","correlationId")}
    d.update(scope="DEVELOPMENT", classification="SYNTHETIC_OR_ENGINEERING", sha256="a"*64, sizeBytes=10,
             createdAt="2026-12-21T00:00:00Z", expiresAt="2026-12-25T00:00:00Z")
    d["objectKey"] = f"development/{d['ownerId']}/{d['taskId']}/{d['artifactId']}"
    return d

class Isolation(unittest.TestCase):
    def test_feature_disabled(self):
        r=rows()
        with self.assertRaises(m.Denied): m.admit(r,"TEST_RUNNER","TEST","postgres","read",r[1])
    def test_explicit_matrix(self):
        r=rows()
        for actor, allowed in m.OPERATIONS.items():
            for binding in r:
                for op in ("read","write","inspect","ddl","delete"):
                    with self.subTest(actor=actor, scope=binding["scope"], engine=binding["engine"], op=op):
                        args=(r,actor,binding["scope"],binding["engine"],op,binding)
                        if (binding["scope"],binding["engine"],op) in allowed:
                            self.assertTrue(m.admit(*args, enabled=True))
                        else:
                            with self.assertRaises(m.Denied): m.admit(*args, enabled=True)
    def test_wrong_actual_identity_even_same_database(self):
        r=rows()
        observed={**r[1],"database":r[1]["database"],"instance":r[0]["instance"]}
        with self.assertRaises(m.Denied): m.admit(r,"TEST_RUNNER","TEST","postgres","read",observed,enabled=True)
    def test_shared_boundaries(self):
        for key in ("credentialRef","instance","network"):
            r=rows();r[1][key]=r[0][key]
            with self.assertRaises(m.Denied):m.validate_bindings(r)
    def test_unknown_and_secret_values(self):
        r=rows();r[1]["credentialRef"]="password=secret"
        with self.assertRaises(m.Denied):m.validate_bindings(r)
        r=rows();r[0]["url"]="jdbc:postgresql://unknown"
        with self.assertRaises(m.Denied):m.validate_bindings(r)
    def test_duplicate(self):
        r=rows()
        with self.assertRaises(m.Denied):m.validate_bindings(r+[r[0]])
    def test_image_pin(self):
        m.validate_images("neo4j:5.26.25@sha256:"+"a"*64,"postgres:17.7-bookworm@sha256:"+"b"*64)
        for image in ("neo4j:latest","neo4j:5.26.25","evil/neo4j:5.26.25@sha256:"+"a"*64):
            with self.assertRaises(m.Denied):m.validate_images(image,"postgres:17.7-bookworm@sha256:"+"b"*64)
    def test_inventory_catalog(self):
        p=ROOT/"docs/architecture/ukg-01/inventory.json"
        d=json.loads(p.read_text())
        self.assertEqual(m.BASE,d["baseCommit"])
        self.assertEqual(d["privilegeObjects"],len(d["catalog"]))
        self.assertEqual(len(d["catalog"]),len({x["object"] for x in d["catalog"]}))
        self.assertTrue(all(x["classification"]=="RESTRICTED_UNTIL_REVIEW" for x in d["catalog"]))
    def test_compose_separation(self):
        for name in ("knowledge","test"):
            s=(ROOT/f"deploy/ukg01/compose.{name}.yml").read_text()
            if name == "knowledge":
                allowed = '    ports:\n      - "127.0.0.1:17687:7687"\n'
                self.assertEqual(s.count(allowed), 1)
                self.assertNotIn("ports:", s.replace(allowed, "", 1))
            else:
                self.assertNotIn("ports:",s)
            self.assertNotIn("external: true",s)
            self.assertNotIn("sakhtyar_pg_data",s)
            self.assertIn("internal: true",s)
            self.assertIn("NEO4J_server_bolt_tls__level: REQUIRED",s)
            self.assertIn("NEO4J_AUTH_FILE",s)
    def test_immutable_evidence(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td)/"test";p.write_bytes(b"a\n")
            expect=hashlib.sha1(b"blob 2\0a\n").hexdigest()
            self.assertIn(expect,m.git_blob(p))
            p.write_bytes(b"a\r\n");self.assertIn(expect,m.git_blob(p))
            p.write_bytes(b"b\n");self.assertNotIn(expect,m.git_blob(p))
    def test_duplicate_json_key(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td)/"test";p.write_text('{"a":1,"a":2}')
            with self.assertRaises(m.Denied):m.read_json(p)

class Artifacts(unittest.TestCase):
    def test_accept(self):
        d=artifact();self.assertTrue(m.validate_artifact(d,d["ownerId"],NOW))
    def test_deny_other_owner(self):
        d=artifact()
        with self.assertRaises(m.Denied):m.validate_artifact(d,uid(),NOW)
    def test_negative_fields(self):
        for key,value in [("scope","REAL"),("classification","RESTRICTED"),("sha256","bad"),
                          ("sizeBytes",100*1024**2+1),("sizeBytes",True),
                          ("objectKey","../real"),("expiresAt","2027-01-01T00:00:00Z"),
                          ("expiresAt","2026-12-21T12:00:00Z")]:
            d=artifact();d[key]=value
            with self.subTest(key=key):
                with self.assertRaises(m.Denied):m.validate_artifact(d,d["ownerId"],NOW)

class Backup(unittest.TestCase):
    def fixture(self,p):
        d={"version":1,"scope":"TEST","snapshotId":uid(),"createdAt":"2026-12-21T00:00:00Z",
           "expiresAt":"2027-01-01T00:00:00Z","artifacts":[]}
        for name in ("postgres.dump.enc","neo4j.dump.enc"):
            f=p/name;f.write_bytes(b"synthetic fixture")
            d["artifacts"].append({"name":name,"sizeBytes":f.stat().st_size,"sha256":m.digest(f)})
        return d
    def test_integrity(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td).resolve();d=self.fixture(p);self.assertTrue(m.verify_backup(p,d,NOW))
    def test_incomplete(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td).resolve();d=self.fixture(p);d["artifacts"].pop()
            with self.assertRaises(m.Denied):m.verify_backup(p,d,NOW)
    def test_tamper(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td).resolve();d=self.fixture(p);(p/"neo4j.dump.enc").write_bytes(b"changed")
            with self.assertRaises(m.Denied):m.verify_backup(p,d,NOW)
    def test_traversal(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td).resolve();d=self.fixture(p);d["artifacts"][0]["name"]="../postgres.dump.enc"
            with self.assertRaises(m.Denied):m.verify_backup(p,d,NOW)
    def test_real_backup_blocked(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td).resolve();d=self.fixture(p);d["scope"]="REAL"
            with self.assertRaises(m.Denied):m.verify_backup(p,d,NOW)

if __name__=="__main__":unittest.main()

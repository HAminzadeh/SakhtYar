import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location("ukg00", Path(__file__).resolve().parents[2] / "scripts/ukg/ukg00.py")
u = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(u)

class Contracts(unittest.TestCase):
    def manifest(self, path="docs/test.md"):
        return {"schemaVersion":"1.0","phase":"UKG-00","branch":"v2",
                "baseCommit":u.BASE,"version":"test","tests":[],"dependencies":[],"files":[
                    {"path":path,"operation":"add","beforeSha256":None,
                     "afterSha256":u.file_hash(b"abc"),"size":3}]}

    def test_manifest_good(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d); (root/"docs").mkdir(); (root/"docs/test.md").write_bytes(b"abc")
            self.assertTrue(u.validate_manifest(self.manifest(),root))
            (root/"docs/test.md").write_bytes(b"bad")
            with self.assertRaises(u.GateError): u.validate_manifest(self.manifest(),root)

    def test_unsafe_paths(self):
        for path in ["../x","a/../x","C:/x","a\\x","/x","a//x","a/.git/x","a:stream","NUL.txt","a.","a /x"]:
            with self.subTest(path=path), self.assertRaises(u.GateError): u.validate_manifest(self.manifest(path))

    def test_duplicate_and_delete(self):
        m=self.manifest(); m["files"].append(dict(m["files"][0],path="DOCS/TEST.MD"))
        with self.assertRaises(u.GateError): u.validate_manifest(m)
        m=self.manifest(); m["files"][0]["operation"]="delete"
        with self.assertRaises(u.GateError): u.validate_manifest(m)

    def test_replace_needs_preimage(self):
        m=self.manifest(); m["files"][0]["operation"]="replace"
        with self.assertRaises(u.GateError): u.validate_manifest(m)
        m["files"][0]["beforeSha256"]="a"*64
        self.assertTrue(u.validate_manifest(m))

    def test_dag(self):
        u.dag({"a":["b"],"b":[]})
        for graph in ({"a":["b"],"b":["a"]},{"a":["missing"]}):
            with self.assertRaises(u.GateError): u.dag(graph)

    def test_evidence(self):
        entry={"id":"UKG-01","owner":"knowledge","status":"PARTIAL","confidence":"PATH_ONLY",
               "evidence":[{"path":"pom.xml","gitBlob":"a"*40}]}
        u.validate_evidence(entry,{"pom.xml":"a"*40})
        with self.assertRaises(u.GateError): u.validate_evidence(entry,{"pom.xml":"b"*40})
        with self.assertRaises(u.GateError): u.validate_evidence(dict(entry,status="COMPLETE"),{"pom.xml":"a"*40})

    def test_tool_missing(self):
        with patch.object(u.subprocess,"run",side_effect=FileNotFoundError):
            with self.assertRaises(u.GateError): u.check_tools()

class Repository(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory(); self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        def run(*a): return subprocess.check_output(["git","-C",str(self.root),*a],stderr=subprocess.DEVNULL).decode().strip()
        self.run=run
        run("init","-b","v2"); run("config","user.email","fixture@example.invalid");run("config","user.name","Fixture")
        run("remote","add","origin","https://github.com/HAminzadeh/SakhtYar.git")
        def put(p,s):
            f=self.root/p;f.parent.mkdir(parents=True,exist_ok=True);f.write_text(s,encoding="utf-8")
        ns='xmlns="http://maven.apache.org/POM/4.0.0"'
        put("backend/pom.xml",f'<project {ns}><modules><module>modules/core</module></modules></project>')
        put("backend/modules/core/pom.xml",f'<project {ns}><artifactId>sakhtyar-core</artifactId></project>')
        run("add",".");run("commit","-m","fixture");self.head=run("rev-parse","HEAD")

    def test_determinism_and_untracked(self):
        first=u.inventory(self.root,self.head,"v2")
        (self.root/"new.txt").write_text("not tracked")
        second=u.inventory(self.root,self.head,"v2")
        self.assertEqual(json.dumps(first,sort_keys=True),json.dumps(second,sort_keys=True))
        self.assertEqual(first["trackedFiles"],2)

    def test_stale_branch_remote_and_access(self):
        with self.assertRaises(u.GateError): u.inventory(self.root,"a"*40,"v2")
        with self.assertRaises(u.GateError): u.inventory(self.root,self.head,"main")
        self.run("remote","set-url","origin","https://example.invalid/other.git")
        with self.assertRaises(u.GateError): u.inventory(self.root,self.head,"v2")
        with self.assertRaises(u.GateError): u.inventory(self.root/"missing",self.head,"v2")

if __name__=="__main__": unittest.main()

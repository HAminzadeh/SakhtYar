import copy
import hashlib
import io
import json
import sqlite3
import sys
import tarfile
import tempfile
import unittest
import uuid
from datetime import datetime, timezone, timedelta
from pathlib import Path
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"scripts/ukg"))
import ukg01_dev_store as store
import ukg01_completion as final
import ukg01_test_isolation as iso
from ukg01 import Denied
from ukg01_auto import secure_windows_acl

def uid(): return str(uuid.uuid4())

class Dev(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory(dir=ROOT.parent)
        self.addCleanup(self.tmp.cleanup)
        self.directory=Path(self.tmp.name).resolve()
        secure_windows_acl(self.directory)
        self.s=store.DevStore(self.directory,ROOT)
        self.owner,self.task,self.worker,self.correlation,self.artifact=[uid() for _ in range(5)]
        self.s.create_task(self.owner,self.task,self.worker,self.correlation,3600)
        now=datetime.now(timezone.utc)
        self.b=b"synthetic"
        self.m=dict(ownerId=self.owner,taskId=self.task,workerId=self.worker,correlationId=self.correlation,artifactId=self.artifact,
          scope="DEVELOPMENT",classification="SYNTHETIC_OR_ENGINEERING",sha256=hashlib.sha256(self.b).hexdigest(),sizeBytes=len(self.b),
          createdAt=(now-timedelta(seconds=1)).isoformat().replace("+00:00","Z"),expiresAt=(now+timedelta(minutes=30)).isoformat().replace("+00:00","Z"),
          objectKey=f"development/{self.owner}/{self.task}/{self.artifact}")
    def test_roundtrip_persistence(self):
        self.s.put(self.owner,self.m,self.b)
        self.s.finish(self.owner,self.task,self.worker,True)
        s=store.DevStore(self.directory,ROOT)
        self.assertEqual(self.b,s.get(self.owner,self.task,self.artifact))
    def test_foreign_owner(self):
        with self.assertRaises(Denied): self.s.put(uid(),self.m,self.b)
        self.s.put(self.owner,self.m,self.b)
        with self.assertRaises(Denied): self.s.get(uid(),self.task,self.artifact)
    def test_wrong_worker(self):
        with self.assertRaises(Denied): self.s.put(self.owner,{**self.m,"workerId":uid()},self.b)
    def test_real_scope(self):
        with self.assertRaises(Denied): self.s.put(self.owner,{**self.m,"scope":"REAL"},self.b)
    def test_tampering(self):
        with self.assertRaises(Denied): self.s.put(self.owner,self.m,b"tampered")
        self.s.put(self.owner,self.m,self.b)
        with self.s.transaction() as db: db.execute("UPDATE artifact SET bytes=?",(b"tampered",))
        with self.assertRaises(Denied): self.s.get(self.owner,self.task,self.artifact)
    def test_terminal_state(self):
        self.s.finish(self.owner,self.task,self.worker,True)
        with self.assertRaises(Denied): self.s.put(self.owner,self.m,self.b)
    def test_failed_task_denies_read(self):
        self.s.put(self.owner,self.m,self.b)
        self.s.finish(self.owner,self.task,self.worker,False)
        with self.assertRaises(Denied): self.s.get(self.owner,self.task,self.artifact)
    def test_expiry_and_purge(self):
        self.s.put(self.owner,self.m,self.b)
        future=datetime.now(timezone.utc)+timedelta(hours=2)
        with patch.object(store,"utc_now",return_value=future):
            with self.assertRaises(Denied): self.s.get(self.owner,self.task,self.artifact)
            self.assertEqual(self.s.purge_expired(),{"tasks":1,"artifacts":1})
    def test_quota(self):
        with patch.object(store,"MAX_TOTAL",1):
            with self.assertRaises(Denied): self.s.put(self.owner,self.m,self.b)
    def test_duplicate(self):
        self.s.put(self.owner,self.m,self.b)
        with self.assertRaises(sqlite3.IntegrityError): self.s.put(self.owner,self.m,self.b)

class Boundary(unittest.TestCase):
    def test_catalog_alignment(self):
        p=json.loads((ROOT/"docs/architecture/ukg-01/inventory.json").read_text())
        self.assertEqual(final.catalog(ROOT)["objects"],p["privilegeObjects"])
    def test_container_validation(self):
        c={"Id":"c","Image":"i","Config":{"Labels":{"ukg01.isolated":"t"}},"HostConfig":{"NetworkMode":"none","Tmpfs":{"/data":"rw"}},"Mounts":[]}
        iso.validate(c,"c","t","i","/data")
        for key,value in [("NetworkMode","bridge"),("PortBindings",{"5432/tcp":[{}]}),("Privileged",True),("Binds",["/x:/data"])]:
            x=copy.deepcopy(c);x["HostConfig"][key]=value
            with self.assertRaises(RuntimeError): iso.validate(x,"c","t","i","/data")
    def test_archive_path_and_digest(self):
        with tempfile.TemporaryDirectory() as td:
            p=Path(td)/"graph.tar"
            for name in ("data/node","../escape"):
                with tarfile.open(p,"w") as t:
                    i=tarfile.TarInfo(name);i.size=3;t.addfile(i,io.BytesIO(b"abc"))
                secure_windows_acl(p)
                h=hashlib.sha256(p.read_bytes()).hexdigest()
                if name.startswith(".."):
                    with self.assertRaises(RuntimeError): final.archive_integrity(p,h)
                else:
                    self.assertEqual(final.archive_integrity(p,h)["files"],1)
                    with self.assertRaises(RuntimeError): final.archive_integrity(p,"0"*64)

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

class PostgresProbe(unittest.TestCase):
    def test_exact_server_denial_markers(self):
        import re
        def server(query):
            self.assertIn("WHEN SQLSTATE '42501' THEN denied := true",query)
            self.assertIn("IF NOT denied THEN",query)
            self.assertIn("SET ROLE ukg_test_runtime;",query)
            self.assertIn("current_user <> 'ukg_test_runtime'",query)
            self.assertNotIn("WHEN OTHERS",query)
            return re.search(r"SELECT '(UKG01_DENIED_42501_[a-z_]+)'",query).group(1)
        self.assertEqual(iso.negative_probes(server),{name:"42501" for name,_ in iso.NEGATIVE_CASES})

    def test_empty_or_wrong_marker_blocks(self):
        for result in ("","42501","UKG01_DENIED_42501_schema_create"):
            with self.subTest(result=result),self.assertRaisesRegex(RuntimeError,"cross_tenant_insert.*missing exact"):
                iso.negative_probes(lambda query:result)

    def test_unexpected_error_is_named_and_sanitized(self):
        import subprocess
        def server(query):
            raise subprocess.CalledProcessError(3,["docker"],stderr=b"ERROR:  23505: secret-marker")
        with self.assertRaisesRegex(RuntimeError,"cross_tenant_insert.*SQLSTATE=23505") as err:
            iso.negative_probes(server)
        self.assertNotIn("secret-marker",str(err.exception))

    def test_forbidden_success_blocks(self):
        import subprocess
        def server(query):
            raise subprocess.CalledProcessError(3,["docker"],stderr=b"ERROR:  P0001: UKG01_FORBIDDEN_OPERATION_SUCCEEDED")
        with self.assertRaisesRegex(RuntimeError,"cross_tenant_insert.*FORBIDDEN_OPERATION_SUCCEEDED"):
            iso.negative_probes(server)

    def test_client_or_transport_denial_is_not_server_proof(self):
        import subprocess
        def server(query):
            raise subprocess.CalledProcessError(3,["docker"],stderr=b"ERROR:  42501: permission denied before probe")
        with self.assertRaisesRegex(RuntimeError,"cross_tenant_insert.*SQLSTATE=42501"):
            iso.negative_probes(server)

    def test_role_verification_refuses_privilege(self):
        from unittest.mock import Mock
        sql=Mock(side_effect=["ukg_test_runtime","t","f"])
        with self.assertRaisesRegex(RuntimeError,"Overprivileged schema"):
            iso.verify_effective_role(sql)

    def test_postgres_only_does_not_claim_neo4j(self):
        import contextlib
        from unittest.mock import patch
        from types import SimpleNamespace
        from unittest.mock import Mock
        neo=SimpleNamespace(smoke=Mock())
        argv=["ukg01_completion.py","--apply","--postgres-only","--postgres-image","sha256:"+"a"*64]
        for status,expected in [("PASS",0),("BLOCKED",2)]:
            out=io.StringIO()
            with patch.object(sys,"argv",argv),patch.object(final,"offline",return_value={"status":"PASS","count":86}),patch.object(final,"catalog",return_value={"status":"PASS"}),patch.object(iso,"smoke",return_value={"status":status}),patch.dict(sys.modules,{"ukg01_graph_recovery":neo}),contextlib.redirect_stdout(out):
                self.assertEqual(final.main(),expected)
                neo.smoke.assert_not_called()
            self.assertIn('"synthetic_neo4j": {\n      "status": "NOT_RUN"',out.getvalue())
            self.assertIn('"synthetic_gate": "'+("PARTIAL" if status=="PASS" else "NO_GO")+'"',out.getvalue())

class PostgresReadiness(unittest.TestCase):
    @staticmethod
    def ready(stamp="start-a",version="170005"):
        return "ukg01_disposable|"+version+"|127.0.0.1|5432|postgres|false|"+stamp

    def test_clients_use_only_explicit_loopback_tcp(self):
        for command in ("psql","pg_dump","pg_restore"):
            args=iso.client_args("fixture",command,"-d","ukg01_disposable",interactive=True)
            self.assertEqual(args[:3],("exec","-i","fixture"))
            self.assertIn('PGPASSWORD="$POSTGRES_PASSWORD"',args[5])
            # Password expansion occurs inside the fixture, not in command arguments.
            self.assertIn(("-h","127.0.0.1","-p","5432","-U","postgres","-w"),
                          tuple(tuple(args[i:i+7]) for i in range(len(args))))
            self.assertNotIn("-p 5432",args)

    def test_wait_requires_three_consecutive_successes_after_failure(self):
        import subprocess
        from unittest.mock import Mock,patch
        err=subprocess.CalledProcessError(2,["psql"],stderr=b"connection refused")
        sql=Mock(side_effect=[self.ready(),err,self.ready(),self.ready(),self.ready()])
        with patch.object(iso.time,"sleep"):
            self.assertEqual(iso.wait_ready(sql),"170005")
        self.assertEqual(sql.call_count,5)

    def test_postmaster_restart_resets_readiness(self):
        from unittest.mock import Mock,patch
        sql=Mock(side_effect=[self.ready(),self.ready("start-b"),self.ready("start-b"),self.ready("start-b")])
        with patch.object(iso.time,"sleep"):
            iso.wait_ready(sql)
        self.assertEqual(sql.call_count,4)

    def test_wrong_version_and_socket_endpoint_fail_closed(self):
        for value in (self.ready(version="160004"),self.ready().replace("127.0.0.1",""),self.ready().replace("|postgres|","|other|")):
            with self.subTest(value=value),self.assertRaises(RuntimeError):
                iso.parse_ready(value)

    def test_connection_error_classification_does_not_disclose_raw_output(self):
        import subprocess
        err=subprocess.CalledProcessError(2,["psql"],stderr=b"password authentication failed: private-marker")
        self.assertEqual(iso.connection_reason(err),"AUTHENTICATION_FAILED")
        self.assertEqual(iso.connection_reason(subprocess.TimeoutExpired(["psql"],5)),"CLIENT_TIMEOUT")

    def test_timeout_remains_blocked(self):
        import subprocess
        from unittest.mock import Mock,patch
        err=subprocess.CalledProcessError(2,["psql"],stderr=b"connection refused")
        with patch.object(iso.time,"monotonic",side_effect=[0,0,1,2]),patch.object(iso.time,"sleep"):
            with self.assertRaisesRegex(RuntimeError,"readiness timeout; last=LISTENER_NOT_READY"):
                iso.wait_ready(Mock(side_effect=err),timeout=2)

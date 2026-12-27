import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts/ukg"))
import ukg01_runtime_final as r
import ukg01_runtime_acl as acl


class RuntimeTests(unittest.TestCase):
    def env(self):
        return {"UKG01_KNOWLEDGE_TLS_DIR": "/private/tls",
                "UKG01_KNOWLEDGE_AUTH_FILE": "/private/knowledge.auth"}

    def info(self, legacy=False):
        return {
            "Id": "a" * 64, "Image": "sha256:approved",
            "Config": {"Labels": {"com.docker.compose.project": r.graph.PROJECT,
                                  "com.docker.compose.service": r.SERVICE},
                       "Env": [k + "=" + v for k, v in r.TLS_ENV.items()]},
            "HostConfig": {"NetworkMode": r.NETWORK,
                           "PortBindings": {} if legacy else {
                               "7687/tcp": [{"HostIp": "127.0.0.1", "HostPort": "17687"}]}},
            "NetworkSettings": {"Networks": {r.NETWORK: {}}, "Ports": {} if legacy else {"7687/tcp": []}},
            "Mounts": [
                {"Type": "volume", "Name": r.VOLUME, "Destination": "/data", "RW": True},
                {"Type": "bind", "Source": "/private/tls", "Destination": "/ssl/bolt", "RW": False},
                {"Type": "bind", "Source": "/private/knowledge.auth", "Destination": "/run/secrets/knowledge_auth", "RW": False}],
            "State": {"Running": True, "Status": "running"},
        }

    def test_exact_container_and_legacy(self):
        self.assertEqual(r.validate_container(self.info(), "sha256:approved", self.env()), r.VOLUME)
        self.assertEqual(r.validate_container(self.info(True), "sha256:approved", self.env(), True), r.VOLUME)
        self.assertEqual(r.validate_container(self.info(True), "sha256:approved", self.env()), r.VOLUME)
        exposed = self.info()
        exposed["NetworkSettings"]["Ports"] = exposed["HostConfig"]["PortBindings"]
        with self.assertRaises(RuntimeError):
            r.validate_container(exposed, "sha256:approved", self.env())

    def test_reject_public_extra_port_wrong_volume_mount_and_identity(self):
        def public(x): x["HostConfig"]["PortBindings"]["7687/tcp"][0]["HostIp"] = "0.0.0.0"
        def extra(x): x["HostConfig"]["PortBindings"]["7474/tcp"] = []
        def volume(x): x["Mounts"][0]["Name"] = "sakhtyar_pg_data"
        def mount(x): x["Mounts"][1]["Source"] = "/wrong"
        def project(x): x["Config"]["Labels"]["com.docker.compose.project"] = "other"
        def network(x): x["NetworkSettings"]["Networks"]["public"] = {}
        def tls(x): x["Config"]["Env"].remove("NEO4J_server_bolt_tls__level=REQUIRED")
        for change in (public, extra, volume, mount, project, network, tls):
            with self.subTest(change=change.__name__):
                info = self.info()
                change(info)
                with self.assertRaises(RuntimeError):
                    r.validate_container(info, "sha256:approved", self.env())

    def test_windows_mount_mapping(self):
        self.assertEqual(r.canonical_mount(r"D:\Private\TLS"), r.canonical_mount("/run/desktop/mnt/host/d/Private/TLS"))

    def test_acl_descriptor_rejects_foreign_inherited_or_owner(self):
        from copy import deepcopy
        sid = "S-1-5-21-123"
        good = {"sid": sid, "owner": sid, "protected": True,
                "rules": [{"sid": sid, "type": "Allow", "rights": acl.FULL_CONTROL, "inherited": False}]}
        acl.verify_acl_descriptor(good)
        for key, value in (("owner","S-1-5-32-544"), ("protected",False), ("rules",[])):
            bad = deepcopy(good); bad[key] = value
            with self.assertRaises(RuntimeError): acl.verify_acl_descriptor(bad)
        for key,value in (("sid","S-1-1-0"),("inherited",True),("type","Deny"),("rights",1)):
            bad = deepcopy(good); bad["rules"][0][key] = value
            with self.assertRaises(RuntimeError): acl.verify_acl_descriptor(bad)

    def test_empty_slot_refuses_foreign_volume_consumer(self):
        with patch.object(r, "docker", side_effect=[r.VOLUME.encode(), b"foreign"]), \
             patch.object(r, "validate_volume"):
            with self.assertRaises(RuntimeError): r.validate_empty_slot({})

    def test_shared_volume_refused(self):
        with patch.object(r, "docker", return_value=(("a"*64)+"\n"+("b"*64)).encode()):
            with self.assertRaises(RuntimeError): r.assert_exclusive_volume({}, "a"*64)

    def test_regression_refuses_empty_or_skipped(self):
        for output, code in (("Ran 0 tests\nOK",0),("Ran 1 test\nOK (skipped=1)",0),("Ran 1 test\nFAILED",1)):
            with patch.object(r.subprocess, "run", return_value=subprocess.CompletedProcess([],code,"",output)):
                with self.assertRaises(RuntimeError): r.regression(Path("."),{})
        with patch.object(r.subprocess, "run", return_value=subprocess.CompletedProcess([],0,"","Ran 64 tests\nOK\n")):
            self.assertEqual(r.regression(Path("."),{})["passed"],64)

    def test_reconcile_requires_explicit_apply(self):
        with self.assertRaises(RuntimeError):
            r.execute(Path("."),Path("."),False,True)

    def test_proxy_exact_binding_and_mount(self):
        import ukg01_bolt_proxy as p
        item = self.proxy_info()
        self.assertEqual(p.validate(r,item,"sha256:approved","/class"), item["Id"])
        item["NetworkSettings"]["Ports"] = {"7687/tcp":[]}
        with self.assertRaises(RuntimeError): p.validate(r,item,"sha256:approved","/class")

    def proxy_info(self):
        import ukg01_bolt_proxy as p
        return {"Id":"b"*64,"Image":"sha256:approved",
            "Config":{"Labels":{"com.docker.compose.project":p.PROJECT,"com.docker.compose.service":p.SERVICE},
                "Entrypoint":p.ENTRY,"Cmd":[],"User":"65534:65534"},
            "HostConfig":{"ReadonlyRootfs":True,"CapDrop":["ALL"],"SecurityOpt":["no-new-privileges:true"],
                "Memory":256*1024*1024,"PidsLimit":96,"NanoCpus":500000000,
                "PortBindings":p.EXPECTED,"Tmpfs":{"/tmp":"rw","/data":"rw","/logs":"rw"}},
            "NetworkSettings":{"Networks":{p.ACCESS:{},p.PRIVATE:{}},"Ports":p.EXPECTED},
            "Mounts":[{"Type":"bind","Destination":p.TARGET,"Source":"/class","RW":False}],
            "State":{"Running":True}}

    def test_proxy_rejects_foreign_network_privilege_and_data(self):
        import ukg01_bolt_proxy as p
        for change in (
            lambda x:x["HostConfig"].update(Privileged=True),
            lambda x:x["NetworkSettings"]["Networks"].update(foreign={}),
            lambda x:x["Mounts"].append({"Type":"volume","Name":r.VOLUME,"Destination":"/data"}),
            lambda x:x["Mounts"][0].update(RW=True),
            lambda x:x["Config"].update(User="root"),
            lambda x:x["HostConfig"].update(PortBindings={})):
            item=self.proxy_info();change(item)
            with self.assertRaises(RuntimeError):p.validate(r,item,"sha256:approved","/class")

    def test_proxy_no_recreate_only_targets_proxy(self):
        import ukg01_bolt_proxy as p
        proxy_id="b"*64
        with patch.object(p,"class_file",return_value=(Path("/class"),"hash")), \
             patch.object(p,"ids",side_effect=[[],[proxy_id]]), \
             patch.object(p,"peers"),patch.object(r,"port_free"), \
             patch.object(r,"docker") as docker, \
             patch.object(r,"obj",return_value=self.proxy_info()), \
             patch.object(r,"sha",return_value="hash"):
            self.assertEqual(p.ensure(r,Path("."),{},"sha256:approved","a"*64)["id"],proxy_id)
            args=docker.call_args.args
            self.assertIn("--no-recreate",args)
            self.assertNotIn("--force-recreate",args)
            self.assertEqual(args[-1],p.SERVICE)

    def test_proxy_compose_no_secret_mount_or_graph_data(self):
        root=Path(__file__).resolve().parents[2]
        s=(root/"deploy/ukg01/compose.bolt-proxy.yml").read_text()
        self.assertIn('127.0.0.1:17687:7687',s)
        self.assertIn('external: true',s)
        self.assertNotIn('knowledge.auth',s)
        self.assertNotIn('graph_data',s)

    def test_posix_acl_rejects_broad_permissions(self):
        if os.name == "nt":
            self.assertIn("Get-Acl", acl.ACL_SCRIPT)
            return  # Windows ACL itself is checked by the live runtime gate.
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"secret";p.write_text("fixture");p.chmod(0o600)
            acl.verify_private(p)
            p.chmod(0o644)
            with self.assertRaises(RuntimeError): acl.verify_private(p)

if __name__ == "__main__":
    unittest.main()

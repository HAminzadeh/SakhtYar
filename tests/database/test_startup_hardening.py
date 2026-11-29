import contextlib, json, os, subprocess, sys, tempfile, unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, patch
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts/database'))
import startup_policy_draft as d
import configure_local_runtime as c
import startup_migration as s
import verify_startup_noop as n

class RoleStub:
    @staticmethod
    def key(o): return o['kind']+':'+o['name']
    @classmethod
    def draft(cls, objects, versions):
        return {'reviewed':False,'role':'sakhtyar_runtime','format':1,'pending_versions':versions,'objects':{cls.key(o):{'decision':'REVIEW','privileges':[],'reason':''} for o in objects if not o['extension']}}
    @staticmethod
    def digest(o): return 'test-digest'
    catalog=MagicMock()

def obj(name, **kw): return dict(kind='table',name=name,extension=False,**kw)
class FuturePolicyTest(unittest.TestCase):
    def test_draft_is_unreviewed_and_keeps_current_policy_untouched(self):
        before=[obj('a'),obj('obsolete'),obj('flyway_schema_history')]
        after=[obj('a'),obj('new'),obj('flyway_schema_history')]
        previous={'reviewed':True,'objects':{'table:a':{'decision':'ALLOW','privileges':['SELECT'],'reason':'old'}}}
        snapshot=json.dumps(previous)
        result=d.build_draft(previous,before,after,[74],{'new':{'privileges':['INSERT'],'forbidden':['DELETE']}},[],RoleStub)
        self.assertFalse(result['reviewed']); self.assertEqual(json.dumps(previous),snapshot)
        self.assertEqual(result['pending_objects'],['table:new']); self.assertEqual(result['review_metadata']['removed_objects'],['table:obsolete'])
        self.assertEqual(result['objects']['table:a']['decision'],'REVIEW'); self.assertEqual(result['objects']['table:new']['privileges'],['INSERT'])
        self.assertEqual(result['objects']['table:flyway_schema_history']['privileges'],['SELECT'])
    def test_changed_object_not_inherited(self):
        result=d.build_draft({'objects':{'table:a':{'decision':'ALLOW','privileges':['UPDATE']}}},[obj('a',rls=False)],[obj('a',rls=True)],[74],{},[74],RoleStub)
        self.assertEqual(result['objects']['table:a']['privileges'],[]); self.assertEqual(result['review_metadata']['missing_migration_minimums'],[74]); self.assertEqual(result['review_metadata']['changed_existing_objects'],['table:a'])
    def test_generate_only_migrates_clone_and_blocks(self):
        with tempfile.TemporaryDirectory() as tmp:
            op=MagicMock(); op.pending=[{'version':74}]; op.entries=op.pending; op.policy={}; op.head='head'; op.work=Path(tmp)
            op.clone.return_value=contextlib.nullcontext(('clone','owner','fake'))
            class GateError(RuntimeError): pass
            def require(ok,msg):
                if not ok: raise GateError(msg)
            m=SimpleNamespace(require=require,history_gate=lambda *a:[],history=lambda *a:[],GateError=GateError)
            RoleStub.catalog.return_value=[obj('a'),obj('new')]
            with self.assertRaisesRegex(GateError,'No live migration applied'):
                d.generate(op,{'objects':{}},[obj('a')],migration_module=m,role_module=RoleStub)
            op.backup.assert_called_once(); self.assertEqual([x.args[0] for x in op.fly.call_args_list],['clone']*3)
            self.assertFalse(json.loads((op.work/'runtime_privileges.FUTURE.DRAFT.json').read_text())['reviewed'])
class SecretsTest(unittest.TestCase):
    def test_clean_preserves_unrelated_values(self):
        raw='POSTGRES_PASSWORD=x\r\nSAKHTYAR_RUNTIME_DB_PASSWORD=private\r\nAPP_DEV_SEED_ENABLED=true\r\nSAKHTYAR_RUNTIME_DB_USER=sakhtyar_runtime\r\n'
        self.assertEqual(c.clean_shared(raw),'POSTGRES_PASSWORD=x\r\nAPP_DEV_SEED_ENABLED=false\r\n')
    def test_duplicate_rejected(self):
        with self.assertRaises(c.Blocked): c.parse('APP_DEV_SEED_ENABLED=true\nAPP_DEV_SEED_ENABLED=false',{c.SEED})
    def test_configuration_move_and_idempotence(self):
        if os.name=='nt': self.skipTest('POSIX fixture; actual Windows ACL test is operator-side')
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve(); subprocess.run(['git','init','-q',str(root)],check=True)
            (root/'.gitignore').write_text('.local/\n.env.observability.local\n')
            (root/'.env.observability.local').write_text(c.PASSWORD+'='+'A'*48+'\n'+c.USER+'='+c.ROLE+'\n'+c.SEED+'=true\n')
            c.configure(root / ".." / root.name); c.configure(root)
            self.assertEqual((root/'.env.observability.local').read_text(),c.SEED+'=false\n')
            self.assertEqual((root/'.local/runtime-db.properties').stat().st_mode&0o777,0o600)
            self.assertIn('A'*48,(root/'.local/runtime-db.properties').read_text())
    def test_conflicting_values_block_without_change(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp).resolve(); subprocess.run(['git','init','-q',str(root)],check=True)
            (root/'.gitignore').write_text('.local/\n.env.observability.local\n'); (root/'.local').mkdir()
            shared=root/'.env.observability.local'; private=root/'.local/runtime-db.properties'
            shared.write_text(c.PASSWORD+'='+'A'*48); private.write_text(c.PASSWORD+'='+'B'*48)
            old=shared.read_bytes()
            with self.assertRaisesRegex(c.Blocked, "Conflicting runtime passwords"): c.configure(root / ".." / root.name)
            self.assertEqual(shared.read_bytes(),old)
class CredentialFormatRegressionTest(unittest.TestCase):
    def test_verbatim_special_assignments(self):
        for value in ('synthetic!@#$%^&*()+=:;?[]{}<>|', '"synthetic!quoted"',
                      "'synthetic!quoted'", r'synthetic\:escaped\u0021',
                      'synthetic=inline # comment-like', 'synthetic trailing  ',
                      '${EXISTING_SECRET}', 'short!existing', 'escaped'+chr(92)*2):
            with self.subTest(case=len(value)):
                raw='  '+c.PASSWORD+' = '+value
                payload=c.private_payload(raw+'\r\n'+c.SEED+'=true\r\n','')
                self.assertEqual(c.assignments(payload,{c.PASSWORD})[c.PASSWORD][0],raw)
    def test_empty_and_ambiguous_are_rejected(self):
        for raw in ('',c.PASSWORD+'=  ', c.PASSWORD+'=one\n'+c.PASSWORD+'=two',
                    c.PASSWORD+':one', 'export '+c.PASSWORD+'=one',
                    c.PASSWORD+'=one\\\ncontinued', 'spring.datasource.password=one',
                    c.PASSWORD+'=one\n'+c.USER+'=another'):
            with self.assertRaises(c.Blocked): c.private_payload(raw,'')
    def test_private_conflicting_alias_or_seed_rejected(self):
        shared=c.PASSWORD+'=existing!secret'
        for private in ('spring.datasource.password=different',c.SEED+'=true',
                        c.PASSWORD+'=different!secret'):
            with self.assertRaises(c.Blocked): c.private_payload(shared,private)
    def test_preserves_unrelated_private_entries(self):
        shared=c.PASSWORD+'=synthetic!secret\r\n'
        old='# private settings\r\nUNRELATED=keep  \r\n'
        out=c.private_payload(shared,old)
        self.assertTrue(out.startswith(old))
        self.assertEqual(c.private_payload('',out),out)
    def fixture(self, tmp):
        root=Path(tmp).resolve(); subprocess.run(['git','init','-q',str(root)],check=True)
        (root/'.gitignore').write_text('.local/\n.env.observability.local\n*.tmp\n')
        shared=root/'.env.observability.local'; private=root/'.local/runtime-db.properties'
        shared.write_bytes(b'\xef\xbb\xbfPOSTGRES_PASSWORD=unrelated\r\n'+c.PASSWORD.encode()+b'=synthetic!@#:=abc  \r\n'+c.SEED.encode()+b'=true\r\n')
        return root,shared,private
    def test_move_bom_crlf_and_idempotence(self):
        # On Windows these content assertions do not depend on icacls privileges
        # in the test runner. The actual ConfigureLocal invocation applies ACLs.
        with tempfile.TemporaryDirectory() as tmp, patch.object(c,'restrict'):
            root,shared,private=self.fixture(tmp)
            with contextlib.redirect_stdout(__import__('io').StringIO()) as out:
                c.configure(root); first=private.read_bytes(); c.configure(root)
            self.assertEqual(private.read_bytes(),first)
            self.assertIn(b'=synthetic!@#:=abc  \r\n',first)
            self.assertEqual(shared.read_bytes(),b'\xef\xbb\xbfPOSTGRES_PASSWORD=unrelated\r\nAPP_DEV_SEED_ENABLED=false\r\n')
            self.assertNotIn('synthetic',out.getvalue())
    def test_private_write_failure_keeps_shared(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(c,'protected_write',side_effect=OSError('synthetic failure')):
            root,shared,private=self.fixture(tmp); original=shared.read_bytes()
            with self.assertRaises(OSError): c.configure(root)
            self.assertEqual(shared.read_bytes(),original); self.assertFalse(private.exists())
    def test_shared_write_failure_keeps_verified_private(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(c,'restrict'):
            root,shared,private=self.fixture(tmp); original=shared.read_bytes(); write=c.protected_write
            def fail_shared(path, data):
                if path==shared: raise OSError('synthetic failure')
                return write(path,data)
            with patch.object(c,'protected_write',side_effect=fail_shared):
                with self.assertRaises(OSError): c.configure(root)
            self.assertEqual(shared.read_bytes(),original)
            self.assertIn(b'synthetic!@#:=abc',private.read_bytes())
            c.configure(root)
    def test_tracked_shared_file_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root,shared,private=self.fixture(tmp); original=shared.read_bytes()
            subprocess.run(['git','-C',str(root),'add','-f',shared.name],check=True)
            with self.assertRaises(c.Blocked): c.configure(root)
            self.assertEqual(shared.read_bytes(),original); self.assertFalse(private.exists())

class StreamTest(unittest.TestCase):
    def test_child_uses_inherited_streams(self):
        with patch.object(s.subprocess,'run',return_value=SimpleNamespace(returncode=7)) as run:
            self.assertEqual(s.run_child(['python','example'],Path.cwd(),{}),7)
            kw=run.call_args.kwargs
            self.assertNotIn('stdout',kw); self.assertNotIn('stderr',kw)
            self.assertEqual(kw['env']['PYTHONUNBUFFERED'],'1')
class NoopTest(unittest.TestCase):
    def report(self):
        return {'mode':'Startup','status':'PASS','head':'head','target':73,'pending':[],
                'gates':{'pending_versions':[],'schema_history':'CURRENT','startup_migration':'NOOP; database already current','live_flyway_checksum':'PASS','runtime_policy':'PASS'}}
    def test_success_and_mutation_gates(self):
        report=self.report(); self.assertTrue(n.verify(report,'head',73))
        for gate in ('live_apply','backup_archive','clone_migration'):
            bad=self.report();bad['gates'][gate]='PASS'
            with self.assertRaises(n.NoopError): n.verify(bad,'head',73)
    def test_wrong_commit_and_version_block(self):
        for head,target in [('other',73),('head',74)]:
            with self.assertRaises(n.NoopError):n.verify(self.report(),head,target)
    def test_latest_startup_skips_verify_but_not_failed_startup(self):
        with tempfile.TemporaryDirectory() as td:
            home=Path(td)
            for name,report in [('20260101-000000-a',self.report()),('20260101-000001-b',dict(self.report(),status='BLOCKED')),('20260101-000002-c',dict(self.report(),mode='Verify'))]:
                f=home/name/'report.json';f.parent.mkdir();f.write_text(json.dumps(report))
            _,latest=n.latest_startup(home);self.assertEqual(latest['status'],'BLOCKED')
            with self.assertRaises(n.NoopError):n.verify(latest,'head',73)
if __name__=='__main__': unittest.main()

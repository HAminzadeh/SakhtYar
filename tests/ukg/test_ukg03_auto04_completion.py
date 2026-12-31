import hashlib, importlib.util, json, tempfile, time, unittest, zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
def module(name,path):
    spec=importlib.util.spec_from_file_location(name,ROOT/path);m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m);return m
build=module('local_build','scripts/ukg/ukg03/auto02/build_artifact.py')
acc=module('local_accept','scripts/ukg/ukg03/auto04/accept_local.py')
H='a'*64;R='b'*40
class Auto04CompletionTests(unittest.TestCase):
    def jar(self,root,wrong=False):
        manifest=('UKG03-AUTO03-MANIFEST/2\t'+R+'\t'+H+'\t'+H+'\tCOMPLETE_DRAFT\n').encode()
        params={'revision':R,'buildId':H,'manifestSha256':hashlib.sha256(manifest).hexdigest()}
        jar=root/'app.jar'
        with zipfile.ZipFile(jar,'w') as z:
            z.writestr('BOOT-INF/classes/META-INF/ukg/auto02.manifest',manifest)
            z.writestr('BOOT-INF/classes/META-INF/build-info.properties','build.sourceCommit='+('c'*40 if wrong else R)+'\nbuild.ukgBuildId='+H+'\nbuild.ukgManifestSha256='+params['manifestSha256']+'\n')
            z.writestr('META-INF/MANIFEST.MF','Start-Class: Fixture\n')
        return jar,params
    def test_artifact_binding(self):
        with tempfile.TemporaryDirectory() as d:
            jar,params=self.jar(Path(d));build.verify_jar(jar,params)
            with self.assertRaisesRegex(ValueError,'JAR_MANIFEST_HASH'):build.verify_jar(jar,{**params,'manifestSha256':H})
            jar,params=self.jar(Path(d),True)
            with self.assertRaisesRegex(ValueError,'JAR_BUILD_INFO_MISMATCH'):build.verify_jar(jar,params)
    def status(self):
        v={'revision':R,'snapshot':H,'contentHash':H,'schemaHash':H,'nodes':10,'edges':9}
        return {'manifestState':'VERIFIED','manifestRevision':R,'persistenceState':'ACTIVE','persistenceEnabled':True,'sync':{'state':'SUCCEEDED'},'stale':False,'sourceChanged':False,'publicationAllowed':False,'localPublicationAllowed':False,'catalogFacts':1,'snapshots':{'current':v}}
    def test_operational_gate(self):
        s=self.status();self.assertEqual(R,acc.version(s,R)['revision'])
        for key,value in [('manifestState','REJECTED'),('persistenceState','DISABLED'),('stale',True),('sourceChanged',True),('catalogFacts',0),('publicationAllowed',True),('localPublicationAllowed',True)]:
            with self.subTest(key=key),self.assertRaises(ValueError):acc.version({**s,key:value},R)
    def test_requires_restart_and_review(self):
        v=acc.version(self.status(),R);now=int(time.time())
        a={'schema':'ukg03-auto04-smoke/1','status':'PASS','observedAt':now-2,'processId':'one','version':v,'publicationAllowed':False,'checks':['manifest','durableSync','catalog','unauthenticatedDenied','snapshots','facts','evidence','impact','agentContext']}
        b={**a,'processId':'two','observedAt':now-1}
        r={'schema':'ukg03-auto04-expert-review/1','version':v,'checks':{k:{'status':'PASS','evidenceSha256':H} for k in acc.REVIEW}}
        statement=acc.prepare((a,H),(b,'c'*64),(r,'d'*64),now)
        self.assertTrue(statement.startswith('UKG03-LOCAL-APPROVAL/1\t'))
        with self.assertRaisesRegex(ValueError,'RESTART'):acc.prepare((a,H),(a,'c'*64),(r,H),now)
        with self.assertRaisesRegex(ValueError,'REVIEW_REQUIRED'):acc.prepare((a,H),(b,'c'*64),({**r,'checks':{}},H),now)

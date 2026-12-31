import importlib.util, json, shutil, subprocess, sys, tempfile, unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
P=ROOT/'scripts/ukg/ukg03/finalization/complete.py'
spec=importlib.util.spec_from_file_location('ukg03_complete',P); c=importlib.util.module_from_spec(spec);spec.loader.exec_module(c)

def sample():
    g=c.base.Graph('a'*40)
    for p,cat in [('backend/modules/a/src/main/java/A.java','java'),('backend/modules/b/src/main/java/B.java','java'),('backend/modules/a/pom.xml','pom'),('frontend/src/a.ts','ts'),('backend/app/src/main/resources/db/migration/V1.sql','sql')]:
        g.file(p,'b'*40,cat,b'one\ntwo\nthree\n')
    p='backend/app/src/main/resources/db/migration/V1.sql';g.fact(p,'SQL_TABLE_DECLARED',1,1,'thing');g.fact(p,'SQL_COLUMN_DECLARED',2,2,'thing.id',owner='thing');g.fact(p,'SQL_REFERENCE_DECLARED',3,3,'thing','thing')
    return c.Overlay(g.snapshot())

def row(mod,kind,owner,target='',offset=0):
    return dict(kind=kind,path=f'backend/modules/{mod}/src/main/java/{mod.upper()}.java',first=1,last=1,owner=owner,target=target,offset=offset,status='STATIC_SOURCE_TARGET')

class FinalizationTests(unittest.TestCase):
    def test_java_cross_module(self):
        o=sample();s=c.merge_java(o,{'a':[row('a','D','A#f()'),row('a','C','A#f()','B#g()',2)],'b':[row('b','D','B#g()')]});self.assertEqual(1,s['sourceTargets']);self.assertEqual(2,len(o.edges));self.assertEqual(o.summary(),o.summary())
    def test_duplicate_target_not_promoted(self):
        o=sample();s=c.merge_java(o,{'a':[row('a','D','A#f()'),row('a','C','A#f()','B#g()',2),row('a','D','B#g()')],'b':[row('b','D','B#g()')]});self.assertEqual(1,s['ambiguousTarget']);self.assertNotIn('sourceTargets',s)
    def test_spoon_does_not_promote_external(self):
        o=sample();r=row('a','C','A#f()','B#g()');r['status']='EXTERNAL_OR_UNRESOLVED';s=c.merge_java(o,{'a':[row('a','D','A#f()'),r,row('a','D','B#g()')]},True);self.assertEqual(1,s['externalOrUnresolved'])
    def test_invalid_source(self):
        with self.assertRaises(ValueError):sample().anchor('secret',1,1,'X')
    def test_bad_trailer(self):
        with self.assertRaises(ValueError):c.java_rows(b'END\t1\t1\n','backend/modules/a')
    def test_typescript_validation(self):
        o=sample();s={'path':'frontend/src/a.ts','first':1,'last':1,'offset':0};data={'covered':['frontend/src/a.ts'],'errors':0,'rows':[{'kind':'TS_STATIC_CALL','from':s,'to':s}]};c.ts_merge(o,data);self.assertEqual(1,len(o.edges));data['errors']=1
        with self.assertRaises(ValueError):c.ts_merge(o,data)
    def test_maven_tree(self):
        raw=b'<project><groupId>x</groupId><artifactId>a</artifactId><version>1</version></project>';tree={'groupId':'x','artifactId':'a','version':'1','children':[{'groupId':'g','artifactId':'b','version':'1'}]};o=sample();r=c.merge_maven(o,'backend/modules/a',raw,json.dumps(tree).encode());self.assertEqual(2,r['dependencyNodes']);self.assertEqual(1,len(o.edges));tree['children'][0]['version']='${x}'
        with self.assertRaises(ValueError):c.pom_tree(raw,json.dumps(tree).encode())
    def test_jacoco_line(self):
        raw=b'<report><package name=""><sourcefile name="A.java"><line nr="1" mi="0" ci="2" mb="0" cb="1"/></sourcefile></package><counter type="LINE" missed="0" covered="1"/></report>'
        o=sample();r=c.merge_coverage(o,'backend/modules/a',raw);self.assertEqual(1,r['mappedLines']);self.assertEqual(2,r['coveredInstructions'])
    def test_catalog(self):
        data={'readonly':'on','roleSafe':True,'canWrite':False,'tables':[{'name':'thing','columns':['id']}],'foreignKeys':[['thing','public','thing']]};o=sample();r=c.reconcile(o,data,'public');self.assertEqual(3,sum(r['counts'].values()));self.assertEqual(3,len(o.edges));data['canWrite']=True
        with self.assertRaises(ValueError):c.reconcile(o,data,'public')
    def test_gate_never_authorizes(self):
        stages={k:{'status':'PASS'} for k in ('baseline','candidateLinks','pinnedWorkspace','javaMaven','typescript','jacoco','postgres','integrity')};r=c.make_report(stages,sample(),'a'*40,{});self.assertFalse(r['publicationAllowed']);self.assertEqual('EVIDENCE_COLLECTED_REVIEW_REQUIRED',r['technicalGate']);stages['postgres']['status']='BLOCKED';self.assertIn('postgres',c.make_report(stages,None,'a'*40,{})['blockers'])
    def test_stage_rollback(self):
        o=sample();r=c.Runner(None,ROOT,ROOT);r.overlay=o
        def fail():o.anchor('frontend/src/a.ts',1,1,'X');raise ValueError('failure')
        self.assertIsNone(r.stage('test',fail));self.assertFalse(o.nodes)
    @unittest.skipUnless(shutil.which('java'),'JDK required')
    def test_real_javac_overload(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);(p/'A.java').write_text('class A { void f(int n){f(n);g();} void f(String n){} void g(){f(1);} }');(p/'cp.txt').write_text('');raw=c.run([c.tool('java'),c.HERE/'JavaAttribution.java',p,p/'cp.txt'],p,60);rows=c.java_rows(raw,'backend/modules/a');targets=[r['target'] for r in rows if r['kind']=='C'];self.assertIn('A#f(int)',targets);self.assertNotIn('A#f(java.lang.String)',targets)
    @unittest.skipUnless(shutil.which('java'),'JDK required')
    def test_real_javac_error_not_pass(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);(p/'A.java').write_text('class A { Missing x; }');(p/'cp.txt').write_text('');raw=c.run([c.tool('java'),c.HERE/'JavaAttribution.java',p,p/'cp.txt'],p,60)
            with self.assertRaises(RuntimeError):c.java_rows(raw,'backend/modules/a')

if __name__=='__main__':unittest.main()

import sys
from pathlib import Path
import unittest
import tempfile
import subprocess
import json
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts/ukg/ukg03'))
import engineering_graph as b
import evidence_graph as e

class EvidenceTests(unittest.TestCase):
    def graph(self):
        g=b.Graph('a'*40)
        for p,cat in [('backend/A.java','java'),('backend/B.java','java'),('db.sql','sql'),('frontend/src/a.ts','ts'),('frontend/src/b.ts','ts')]:
            g.file(p,'b'*40,cat,b'x\ny\nz')
        return g
    def test_links_and_ambiguity(self):
        g=self.graph()
        g.fact('backend/A.java','TYPE',1,1,'p.A')
        g.fact('backend/B.java','EXTENDS',1,1,'p.B','p.A')
        g.fact('db.sql','SQL_TABLE_DECLARED',1,1,'foo')
        g.fact('db.sql','SQL_REFERENCE_DECLARED',2,2,'bar','foo')
        g.fact('frontend/src/a.ts','TS_IMPORT',1,1,'','./b')
        g.fact('backend/A.java','ROUTE_REQUESTMAPPING',1,1,'p.A','/api/v1')
        g.fact('backend/A.java','ROUTE_GETMAPPING',2,2,'p.A#get()','/x/{id}')
        call={'path':'frontend/src/a.ts','line':2,'method':'GET','route':'/api/v1/x/{}'}
        result=e.candidate_links(g.snapshot(),[call])
        self.assertEqual({'EXTENDS_FQN_CANDIDATE','DDL_REFERENCE_NAME_MATCH','TS_RELATIVE_IMPORT_CANDIDATE','API_ROUTE_SHAPE_CANDIDATE'},{x['kind'] for x in result['links']})
        self.assertTrue(all(x['confidence']=='CANDIDATE' for x in result['links']))
        g.fact('backend/B.java','ROUTE_REQUESTMAPPING',1,1,'p.B','/api/v1')
        g.fact('backend/B.java','ROUTE_GETMAPPING',2,2,'p.B#get()','/x/{key}')
        result=e.candidate_links(g.snapshot(),[call])
        self.assertEqual(1,result['ambiguous']['API_ROUTE_SHAPE_CANDIDATE'])
        self.assertFalse(any(x['kind']=='API_ROUTE_SHAPE_CANDIDATE' for x in result['links']))
    def test_bad_line(self):
        g=self.graph()
        with self.assertRaises(ValueError):e.candidate_links(g.snapshot(),[{'path':'frontend/src/a.ts','line':4,'method':'GET','route':'/api/x'}])
    def test_effective_maven_external(self):
        raw=b'<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>x</groupId><artifactId>a</artifactId><version>1</version><dependencies><dependency><groupId>x</groupId><artifactId>b</artifactId><version>${missing}</version></dependency></dependencies></project>'
        result=e.effective_pom_summary(raw);self.assertEqual(1,result['projects']);self.assertEqual(1,result['unresolvedCoordinates']);self.assertEqual('EXTERNAL_UNVERIFIED',result['provenance'])
        self.assertEqual(1,e.effective_pom_summary(raw.replace(b' xmlns="http://maven.apache.org/POM/4.0.0"',b''))['projects'])
        with self.assertRaises(ValueError): e.effective_pom_summary(b'<!DOCTYPE x [<!ENTITY z SYSTEM "file:///x">]><project/>')
    def test_jacoco_counts_and_dtd(self):
        raw=b'<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd"><report name="private"><counter type="LINE" missed="3" covered="7"/></report>'
        r=e.jacoco_summary(raw);self.assertEqual(7,r['counters']['LINE']['covered']);self.assertEqual(b.digest(raw),r['reportSha256']);self.assertNotIn('private',json.dumps(r))
        with self.assertRaises(ValueError): e.jacoco_summary(b'<!DOCTYPE report SYSTEM "https://bad.invalid/x"><report/>')
    def test_prepare_pinned_not_dirty(self):
        with tempfile.TemporaryDirectory() as d:
            repo=Path(d)/'repo';repo.mkdir();subprocess.run(['git','init','-q',str(repo)],check=True)
            p=repo/'backend/modules/x/src/main/java/A.java';p.parent.mkdir(parents=True);p.write_text('class A {}')
            subprocess.run(['git','-C',str(repo),'add','.'],check=True);subprocess.run(['git','-C',str(repo),'-c','user.name=fixture','-c','user.email=f@x.invalid','commit','-qm','fixture'],check=True)
            revision=b.git(repo,'rev-parse','HEAD').decode().strip();p.write_text('DIRTY')
            dest=Path(d)/'prepared';self.assertEqual(1,e.prepare_semantic(repo,revision,dest)['javaMainFiles']);self.assertEqual('class A {}',(dest/p.relative_to(repo)).read_text())
            with self.assertRaises(ValueError): e.prepare_semantic(repo,revision,repo/'bad')
    def test_jpa_explicit_names_only(self):
        import base64
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'A.java';p.write_text('import jakarta.persistence.Entity; import jakarta.persistence.Table; @Entity @Table(name="foo") class A {} @Entity @Table(name=UNKNOWN) class B {}')
            rows=e.java_tables({str(p):'backend/A.java'},[base64.urlsafe_b64encode(str(p).encode()).decode().rstrip('=')]);self.assertEqual(1,len(rows));self.assertEqual('foo',rows[0]['table'])
            g=self.graph();g.fact('db.sql','SQL_TABLE_DECLARED',1,1,'foo')
            r=e.candidate_links(g.snapshot(),entity_tables=rows);self.assertEqual('JPA_TABLE_NAME_CANDIDATE',r['links'][0]['kind'])
    def test_ts_wrapper_when_installed(self):
        compiler=ROOT/'frontend/node_modules/typescript/lib/typescript.js'
        if not compiler.is_file(): self.skipTest('Project compiler unavailable')
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'f.ts';p.write_text("import {api as request} from '../api/client'; request(`/api/v1/x/${id}?private=secret`, {method:'POST'}); request('/api/v1/x',{...opts}); other('/api/v1/x');")
            proc=subprocess.run(['node',str(ROOT/'scripts/ukg/ukg03/trace-typescript.cjs'),str(ROOT)],input=json.dumps([{'path':'frontend/src/pages/f.ts','file':str(p)}]),text=True,capture_output=True,check=True)
            rows=json.loads(proc.stdout)['rows'];self.assertEqual([{'line':1,'method':'POST','route':'/api/v1/x/{}'}],rows)
if __name__=='__main__':unittest.main()

import json, tempfile, unittest, shutil
from pathlib import Path
from test_ukg03_finalization import c, sample, row

class Auto01Tests(unittest.TestCase):
    def test_attributed_candidate_links(self):
        o=sample()
        rows=[row('a','T','I'),row('a','T','A'),row('a','S','A','I'),
              row('a','A','A','org.springframework.stereotype.Service'),
              row('a','F','A#dep','I'),row('a','A','A#dep','org.springframework.beans.factory.annotation.Autowired'),
              row('a','D','A#f()'),row('a','D','I#f()'),row('a','O','A#f()','I#f()'),
              row('a','V','A#f()','I#f()')]
        c.auto01.enrich(o,{'a':rows})
        kinds={e['kind'] for e in o.edges.values()}
        self.assertIn('SPRING_INJECTION_CANDIDATE',kinds)
        self.assertIn('JAVA_POSSIBLE_DISPATCH_TARGET',kinds)
        self.assertIn('JAVA_OVERRIDES',kinds)
        self.assertTrue(all(e['confidence']=='CANDIDATE' for e in o.edges.values() if e['kind']=='JAVA_POSSIBLE_DISPATCH_TARGET'))
    def test_orm_key_and_security(self):
        o=sample()
        stats=c.auto01.enrich(o,{'a':[row('a','T','A'),row('a','A','A','jakarta.persistence.Table|name=thing'),
          row('a','A','A','jakarta.persistence.IdClass'),row('a','A','A#key','jakarta.persistence.Id'),
          row('a','A','A#method()','org.springframework.security.access.prepost.PreAuthorize')]})
        self.assertEqual(3,stats['ormAnnotations'])
        self.assertEqual(1,stats['securityOrValidationAnnotations'])
        self.assertIn('ORM_EXPLICIT_TABLE_CANDIDATE',{e['kind'] for e in o.edges.values()})
    def test_python_no_execution(self):
        g=c.base.Graph('a'*40)
        contents={'scripts/pkg/a.py':b'from . import b\nimport pkg.b\nraise Exception()\n','scripts/pkg/b.py':b'x=1\n'}
        for p,b in contents.items():g.file(p,'b'*40,'python',b)
        o=c.Overlay(g.snapshot());stats=c.auto01.python_imports(o,lambda p:contents[p].decode())
        self.assertGreaterEqual(stats['matched'],1)
        self.assertTrue(all(e['confidence']=='CANDIDATE' for e in o.edges.values()))
    def test_tamper_and_dangling(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);(p/'x').write_bytes(b'a');m={'x':c.sha(b'a')};c.verify_tree(p,m)
            (p/'x').write_bytes(b'b')
            with self.assertRaisesRegex(ValueError,'PINNED_SOURCE_CHANGED'):c.verify_tree(p,m)
        o=sample();o.edges['bad']={'id':'bad','from':'no','to':'no'}
        with self.assertRaisesRegex(ValueError,'DANGLING_EDGE'):c.auto01.validate(o)
    def test_safe_diagnostic_and_manifest(self):
        self.assertEqual('OFFLINE_CACHE_MISS',c.diagnostic_code(b'secret: offline mode'))
        o=sample();o.anchor('frontend/src/a.ts',1,1,'X','hidden-value')
        m=c.auto01.draft_manifest(o,{},'c'*64)
        self.assertNotIn('hidden-value',json.dumps(m));self.assertFalse(m['publicationAllowed'])
        self.assertEqual('ukg03-auto01-manifest/1',m['schema'])
        self.assertEqual('DEFERRED',c.auto01.migration_summary(o)['schemaEquivalence'])
    @unittest.skipUnless(shutil.which('java'),'JDK required')
    def test_actual_override(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);(p/'A.java').write_text('interface I { void f(); } class A implements I { public void f() {} void g(I i){i.f();} }')
            (p/'cp').write_text('')
            raw=c.run([c.tool('java'),c.HERE/'JavaAttribution.java',p,p/'cp'],p)
            rows=c.java_rows(raw,'backend/modules/a')
            self.assertTrue(any(r['kind']=='O' and r['target']=='I#f()' for r in rows))
            self.assertTrue(any(r['kind']=='V' and r['target']=='I#f()' for r in rows))

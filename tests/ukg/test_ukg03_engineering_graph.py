import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import subprocess
import shutil

ROOT=Path(__file__).resolve().parents[2]
SPEC=importlib.util.spec_from_file_location("engineering_graph",ROOT/"scripts/ukg/ukg03/engineering_graph.py")
m=importlib.util.module_from_spec(SPEC);SPEC.loader.exec_module(m)

class GraphTests(unittest.TestCase):
    def graph(self):
        return m.Graph("a"*40)

    def test_hash_revision_and_bounds(self):
        g=self.graph(); g.file("X.java","b"*40,"java",b"x\ny")
        with self.assertRaises(ValueError): g.fact("X.java","TYPE",1,3,"x")
        with self.assertRaises(ValueError): g.edge("x","y","INVALID")
        one=g.fact("X.java","CALL",1,1,"f",offsets=(0,1))
        two=g.fact("X.java","CALL",1,1,"f",offsets=(2,3))
        self.assertNotEqual(one,two)
        self.assertEqual(g.facts[one]["evidence"]["sha256"],m.digest(b"x\ny"))
        self.assertFalse(g.snapshot()["publicationAllowed"])

    def test_maven_declared_not_effective(self):
        g=self.graph()
        for name,dep in (("a","b"),("b","a")):
            path=f"backend/modules/{name}/pom.xml"
            raw=f'<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>x</groupId><artifactId>{name}</artifactId><dependencies><dependency><groupId>x</groupId><artifactId>{dep}</artifactId><scope>test</scope><optional>true</optional></dependency></dependencies></project>'.encode()
            g.file(path,"b"*40,"pom",raw);m.maven(g,path,raw)
        m.link(g)
        s=g.snapshot();self.assertEqual(2,sum(e["kind"]=="DECLARED_DEPENDS_ON" for e in s["edges"]))
        a=next(x["id"] for x in s["facts"] if x["kind"]=="MAVEN_MODULE" and x["symbol"]=="x:a")
        self.assertEqual(1,len(m.affected(s,a)["affected"]))
        self.assertEqual(1,len(m.cycles(s)))
        self.assertEqual(2,len(m.cycles(s)[0]))
        self.assertTrue(m.affected(s,a,max_depth=0)["truncated"])
        self.assertEqual({"DECLARED_ONLY"},{f["status"] for f in s["files"].values()})
        self.assertEqual(s,g.snapshot())

    def test_unsafe_xml_rejected(self):
        g=self.graph();raw=b'<!DOCTYPE x [<!ENTITY x SYSTEM "file:///etc/passwd">]><project/>'
        g.file("x","b"*40,"pom",raw)
        with self.assertRaises(ValueError):m.maven(g,"x",raw)

    def test_secret_values_not_extracted(self):
        g=self.graph(); raw=b"password=DO_NOT_EXPORT_THIS_VALUE\nTOKEN=DO_NOT_EXPORT_THIS_VALUE"
        g.file("config/example.properties","b"*40,"config",raw)
        m.lexical(g,"config/example.properties",raw,"config")
        self.assertNotIn("DO_NOT_EXPORT_THIS_VALUE",json.dumps(g.snapshot()))

    def test_sql_ddl_subset_and_no_literals(self):
        raw="""-- CREATE TABLE nonexistent(id int);
CREATE TABLE public.a (id bigint PRIMARY KEY, ref bigint REFERENCES public.b(id), x text DEFAULT 'private fixture');
ALTER TABLE public.a RENAME COLUMN x TO y;
CREATE INDEX ix ON public.a(id); SELECT 1;"""
        facts,unknown=m._SQL.facts(raw)
        self.assertIn(("SQL_REFERENCE_DECLARED",2,"public.a","public.b",""),facts)
        self.assertIn(("SQL_COLUMN_RENAME_DECLARED",3,"public.a.x","y","public.a"),facts)
        self.assertEqual(1,unknown)
        self.assertNotIn("private fixture",str(facts))
        self.assertNotIn("nonexistent",str(facts))
        with self.assertRaises(ValueError):m._SQL.facts("CREATE TABLE a(x varchar(4);")

    def test_bom_python_source(self):
        g=self.graph();raw=b"\xef\xbb\xbfdef example():\n    return 'secret fixture'\n"
        g.file("scripts/example.py","b"*40,"python",raw)
        m.lexical(g,"scripts/example.py",raw,"python")
        self.assertEqual("SYNTAX_ONLY",g.files["scripts/example.py"]["status"])
        self.assertNotIn("secret fixture",json.dumps(g.snapshot()))

    def test_yaml_anchors_and_masked_env(self):
        try: import yaml
        except ImportError: self.skipTest("PyYAML not installed")
        g=self.graph()
        raw=b"services:\n  db: &base {image: private-image}\n  api:\n    depends_on: [db]\n    environment: {TOKEN: SECRET_TEST_LITERAL}\n  clone: *base\n"
        g.file("deploy/test.yml","b"*40,"config",raw)
        m.lexical(g,"deploy/test.yml",raw,"config")
        self.assertEqual(1,len(g.edges))
        self.assertTrue(any(f["kind"]=="ENV_KEY" and f["symbol"]=="TOKEN" for f in g.facts.values()))
        self.assertNotIn("SECRET_TEST_LITERAL",json.dumps(g.snapshot()))
        self.assertNotIn("private-image",json.dumps(g.snapshot()))

    def test_route_candidates_and_collisions(self):
        g=self.graph();p="A.java";g.file(p,"b"*40,"java",b"a\nb\nc")
        g.fact(p,"ROUTE_REQUESTMAPPING",1,1,"p.A","/api")
        g.fact(p,"ROUTE_GETMAPPING",2,2,"p.A#a()","/item/{id}")
        g.fact(p,"ROUTE_GETMAPPING",3,3,"p.A#b()","/item/{key}")
        routes=m.route_candidates(g.snapshot())
        self.assertEqual(2,len(routes["routes"]))
        self.assertEqual(1,len(routes["collisionCandidates"]))
        self.assertEqual("UNVERIFIED",routes["routes"][0]["runtime"])

    def test_java_ast_overloads_lambdas_and_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            g=self.graph();files=[]
            samples={"A.java":b"""package f; @interface Mark {} interface I {void f(int i);}
@Mark class A<T> implements I { int value; public void f(int i) { run();run(); } void f(String s) { Runnable r=()->run(); } void run() { run(); } }""",
                     "Broken.java":b"class Broken { void broken( { }"}
            for path,raw in samples.items():
                p=Path(tmp)/path;p.write_bytes(raw);g.file(path,"b"*40,"java",raw);files.append((path,p))
            m.java_extract(g,files);m.link(g)
            self.assertEqual("PARSE_ERROR",g.files["Broken.java"]["status"])
            self.assertEqual("NO_CLASSPATH",g.files["A.java"]["status"])
            symbols={x["symbol"] for x in g.facts.values() if x["kind"]=="METHOD"}
            self.assertIn("f.A#f(int)",symbols);self.assertIn("f.A#f(String)",symbols)
            self.assertTrue(any(x["kind"]=="LAMBDA_UNRESOLVED" for x in g.facts.values()))
            self.assertEqual(4,sum(x["kind"]=="CALL_UNRESOLVED" and x["target"]=="run/0" for x in g.facts.values()))
            self.assertFalse(any(x["kind"]=="FIELD" and x["symbol"].endswith("#r") for x in g.facts.values()))

    def test_git_pins_committed_blob_not_dirty(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp);subprocess.run(["git","init","-q",str(p)],check=True)
            file=p/"backend/pom.xml";file.parent.mkdir();file.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><groupId>x</groupId><artifactId>a</artifactId></project>')
            subprocess.run(["git","-C",str(p),"add","."],check=True)
            subprocess.run(["git","-C",str(p),"-c","user.name=Fixture","-c","user.email=fixture@example.invalid","commit","-qm","fixture"],check=True)
            sha=m.git(p,"rev-parse","HEAD").decode().strip()
            file.write_text("DIRTY_SECRET")
            result=m.extract(p,sha)
            self.assertNotIn("DIRTY_SECRET",json.dumps(result))
            self.assertEqual("x:a",result["facts"][0]["symbol"])
            with self.assertRaises(ValueError):m.tracked(p,"HEAD")

    def test_typescript_adapter_when_installed(self):
        if not (ROOT/"frontend/node_modules/typescript/lib/typescript.js").is_file():
            self.skipTest("Project TypeScript compiler not installed")
        with tempfile.TemporaryDirectory() as tmp:
            g=self.graph();raw=b"import {x} from './api'; export const A=()=>x();"
            p=Path(tmp)/"source.ts";p.write_bytes(raw)
            g.file("frontend/src/source.ts","b"*40,"ts",raw)
            m.ts_extract(g,[("frontend/src/source.ts",p)],ROOT)
            self.assertTrue(any(f["kind"]=="TS_IMPORT" for f in g.facts.values()))
            self.assertTrue(any(f["kind"]=="TS_CALL_UNRESOLVED" for f in g.facts.values()))

if __name__=="__main__":unittest.main()

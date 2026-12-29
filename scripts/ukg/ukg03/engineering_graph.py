"""Private, read-only engineering extraction candidate, not a published UKG snapshot."""
from __future__ import annotations

import argparse
import base64
import collections
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import importlib.util
_SQL_SPEC=importlib.util.spec_from_file_location("ukg03_sql_syntax",Path(__file__).with_name("sql_syntax.py"))
_SQL=importlib.util.module_from_spec(_SQL_SPEC);_SQL_SPEC.loader.exec_module(_SQL)

SCHEMA = "ukg03-engineering-draft/1"
LIMIT_FILES = 4000
LIMIT_BYTES = 2_000_000
LIMIT_FACTS = 150_000
LIMIT_TOTAL = 100_000_000
SHA = re.compile(r"[0-9a-f]{40}")
SAFE = re.compile(r"[\w$#@.(),<>?&\[\]{}/:*+ -]{0,512}", re.UNICODE)
ROOT = Path(__file__).resolve().parents[3]
MODULE = re.compile(r"backend/(?:modules/[^/]+|app)/pom\.xml$")
MAVEN_NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def digest(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def key(*parts: str) -> str:
    return digest(json.dumps(parts, ensure_ascii=True, separators=(",", ":")).encode())


def git(root, *args):
    return subprocess.run(["git", "-C", str(root), *args], check=True,
                          capture_output=True, timeout=120).stdout


def category(p):
    if any(x in PurePosixPath(p).parts for x in ("target", "node_modules", "vendor", "generated", "dist", "archive", "artifacts")):
        return None
    if p.startswith("backend/") and p.endswith(".java") and "/src/" in p:
        return "java"
    if p == "backend/pom.xml" or MODULE.fullmatch(p):
        return "pom"
    if p.startswith("frontend/src/") and p.endswith((".ts", ".tsx")):
        return "ts"
    if p.startswith("backend/app/src/main/resources/db/migration/") and p.endswith(".sql"):
        return "sql"
    if p.startswith(".github/workflows/") and p.endswith((".yaml", ".yml")):
        return "ci"
    if p.startswith(("deploy/", "config/")) and p.endswith((".yaml", ".yml", ".properties", ".env.example")):
        return "config"
    if p.startswith("docs/architecture/") and re.search(r"(?:ADR|ADRS).*\.md$", p, re.I):
        return "adr"
    if p.startswith(("scripts/", "python/")) and p.endswith(".py"):
        return "python"
    return None


def clean(s):
    # No bodies, quoted strings, credentials/config values or diagnostics in graph.
    if not isinstance(s, str) or not SAFE.fullmatch(s):
        return "<unresolved>"
    return s


def tracked(root, revision):
    if not SHA.fullmatch(revision):
        raise ValueError("full commit SHA required")
    if git(root, "rev-parse", revision + "^{commit}").decode().strip() != revision:
        raise ValueError("revision is not the selected commit")
    tree = git(root, "ls-tree", "-r", "-z", revision)
    selected = []
    for row in tree.split(b"\0"):
        if not row:
            continue
        meta, rawpath = row.split(b"\t", 1)
        mode, kind, oid = meta.decode().split()
        p = rawpath.decode("utf-8", "strict")
        cat = category(p)
        if cat:
            if mode not in ("100644", "100755") or kind != "blob":
                raise ValueError("nonregular tracked source in selected scope")
            if "\\" in p or any(i in ("", ".", "..") for i in p.split("/")) or ":" in p:
                raise ValueError("unsafe tracked path")
            selected.append((p, oid, cat))
    if len(selected) > LIMIT_FILES:
        raise ValueError("source file limit exceeded")
    return sorted(selected)


class Graph:
    def __init__(self, revision):
        self.revision = revision
        self.files = {}
        self.facts = {}
        self.edges = {}
        self.issues = []

    def file(self, path, oid, cat, raw):
        if len(raw) > LIMIT_BYTES:
            self.issues.append({"path": path, "code": "SOURCE_LIMIT"})
            return False
        self.files[path] = {"blob": oid, "sha256": digest(raw), "category": cat,
                            "lines": max(1, raw.count(b"\n") + 1), "status": "UNVERIFIED"}
        return True

    def fact(self, path, kind, first, last, symbol="", target="", owner="", confidence=1.0, extractor="lexical", offsets=None):
        f = self.files[path]
        if not (1 <= first <= last <= f["lines"] and 0 <= confidence <= 1):
            raise ValueError("invalid evidence")
        symbol, target, owner = map(clean, (symbol, target, owner))
        ident = key(path, kind, str(first), str(last), str(offsets), symbol, target, owner)
        node = {"id": ident, "kind": kind, "symbol": symbol, "target": target, "owner": owner,
                "evidence": {"path": path, "sha256": f["sha256"], "commit": self.revision,
                             "firstLine": first, "lastLine": last, "confidence": confidence,
                             "extractor": extractor, "extractorVersion": "1"}}
        if offsets is not None:
            if not (0 <= offsets[0] < offsets[1]): raise ValueError("invalid source offsets")
            node["evidence"]["utf16Offsets"] = list(offsets)
        self.facts[ident] = node
        if len(self.facts) > LIMIT_FACTS:
            raise ValueError("fact limit exceeded")
        return ident

    def edge(self, src, dst, kind, evidence_from=None):
        if src not in self.facts or dst not in self.facts:
            raise ValueError("orphan edge")
        ident = key(src, kind, dst)
        self.edges[ident] = {"id": ident, "from": src, "to": dst, "kind": kind,
                             "evidence": self.facts[evidence_from or src]["evidence"]}
        if len(self.edges) > LIMIT_FACTS:
            raise ValueError("edge limit exceeded")

    def snapshot(self):
        body = {"schema": SCHEMA, "commit": self.revision, "scope": "DEV", "state": "DRAFT",
                "publicationAllowed": False, "runtimeWiring": "UNVERIFIED",
                "files": dict(sorted(self.files.items())), "facts": sorted(self.facts.values(), key=lambda x:x["id"]),
                "edges": sorted(self.edges.values(), key=lambda x:x["id"]),
                "issues": sorted(self.issues, key=lambda x:(x["path"],x["code"]))}
        body["contentHash"]=digest(json.dumps(body,ensure_ascii=True,sort_keys=True,separators=(",",":")).encode())
        return body


def maven(g, path, raw):
    if re.search(rb"<!\s*(DOCTYPE|ENTITY)", raw, re.I):
        raise ValueError("unsafe XML")
    root = ET.fromstring(raw)
    if root.tag != "{http://maven.apache.org/POM/4.0.0}project":
        raise ValueError("not a Maven project")
    def get(n, name, default=""):
        return (n.findtext("m:"+name, default=default, namespaces=MAVEN_NS) or "").strip()
    aid = get(root,"artifactId")
    parent = root.find("m:parent", MAVEN_NS)
    group = get(root,"groupId") or (get(parent,"groupId") if parent is not None else "")
    mid = g.fact(path,"MAVEN_MODULE",1,g.files[path]["lines"],group+":"+aid,extractor="maven-xml")
    for section, expr in (
        ("MAVEN_DECLARED", "m:dependencies/m:dependency"),
        ("MAVEN_MANAGED", "m:dependencyManagement/m:dependencies/m:dependency"),
        ("MAVEN_PLUGIN", "m:build/m:plugins/m:plugin"),
        ("MAVEN_PLUGIN_MANAGED", "m:build/m:pluginManagement/m:plugins/m:plugin"),
        ("MAVEN_PROFILE_DECLARED", "m:profiles/m:profile/m:dependencies/m:dependency")):
        for dep in root.findall(expr, MAVEN_NS):
            coord = get(dep,"groupId")+":"+get(dep,"artifactId")
            qualifier = get(dep,"scope","compile")+":"+get(dep,"optional","false")+":"+get(dep,"version")
            d = g.fact(path,section,1,g.files[path]["lines"],coord,qualifier,group+":"+aid,extractor="maven-xml")
            g.edge(mid,d,"DECLARES")
    g.files[path]["status"]="DECLARED_ONLY"


def lexical(g, path, raw, cat):
    text = raw.decode("utf-8", "strict")
    if cat == "python":
        import ast
        tree = ast.parse(raw, filename="<source>")
        for n in ast.walk(tree):
            if isinstance(n, (ast.ClassDef,ast.FunctionDef,ast.AsyncFunctionDef)):
                g.fact(path,"PY_DECLARATION",n.lineno,n.end_lineno,n.name,extractor="python-ast")
        g.files[path]["status"]="SYNTAX_ONLY"
    elif cat == "adr":
        # No rationale/body or approval guessed from prose.
        g.fact(path,"ADR_CANDIDATE",1,g.files[path]["lines"],extractor="path-inventory")
        g.files[path]["status"]="APPROVAL_UNVERIFIED"
    elif cat == "sql":
        # Parse only the explicitly supported PostgreSQL DDL subset.
        facts,unsupported=_SQL.facts(text)
        for kind,n,symbol,target,owner in facts:
            g.fact(path,kind,n,n,symbol,target,owner,confidence=.6,extractor="postgres-ddl-subset")
        g.files[path]["status"]="DDL_SUBSET_ONLY"
        if unsupported:g.issues.append({"path":path,"code":"SQL_UNSUPPORTED_STATEMENTS","count":unsupported})
    elif cat in ("config","ci") and path.endswith((".yaml",".yml")):
        try:
            import yaml
        except ImportError:
            g.files[path]["status"]="YAML_NOT_AVAILABLE";return
        # Compose node graph, don't construct arbitrary tags or expand aliases.
        # The input is bounded; reject excessive events/depth and non-string names.
        depth=0
        for i,event in enumerate(yaml.parse(text,Loader=yaml.SafeLoader)):
            if i>=100000:raise ValueError("YAML event limit")
            if isinstance(event,(yaml.MappingStartEvent,yaml.SequenceStartEvent)):depth+=1
            if isinstance(event,(yaml.MappingEndEvent,yaml.SequenceEndEvent)):depth-=1
            if depth>64:raise ValueError("YAML depth limit")
        doc=yaml.compose(text,Loader=yaml.SafeLoader)
        def mapping(node):
            if not isinstance(node,yaml.MappingNode):return {}
            result={}
            for k,v in node.value:
                if isinstance(k,yaml.ScalarNode) and k.tag=="tag:yaml.org,2002:str":
                    if k.value in result:raise ValueError("duplicate YAML key")
                    result[k.value]=(k,v)
            return result
        top=mapping(doc)
        for key_name,kind in (("jobs","CI_JOB"),("services","COMPOSE_SERVICE"),("networks","COMPOSE_NETWORK")):
            if key_name not in top:continue
            entries=mapping(top[key_name][1]);ids={}
            for name,(node,value) in entries.items():
                if not re.fullmatch(r"[A-Za-z0-9_.-]{1,120}",name):continue
                ids[name]=g.fact(path,kind,node.start_mark.line+1,node.end_mark.line+1,name,extractor="yaml-compose")
            for name,(node,value) in entries.items():
                if name not in ids:continue
                data=mapping(value)
                for dep_key in ("needs","depends_on"):
                    if dep_key not in data:continue
                    target=data[dep_key][1]
                    names=([target.value] if isinstance(target,yaml.ScalarNode) else
                           [n.value for n in target.value if isinstance(n,yaml.ScalarNode)] if isinstance(target,yaml.SequenceNode)
                           else list(mapping(target)))
                    for n in names:
                        if n in ids:g.edge(ids[name],ids[n],"DECLARED_INFRA_DEPENDS_ON")
                for env_key in ("environment","env"):
                    if env_key not in data:continue
                    for env,(k,_) in mapping(data[env_key][1]).items():
                        if re.fullmatch(r"[A-Z][A-Z0-9_]{0,100}",env):
                            g.fact(path,"ENV_KEY",k.start_mark.line+1,k.end_mark.line+1,env,owner=name,extractor="yaml-compose")
        g.files[path]["status"]="YAML_DECLARED_ONLY"
    else:
        # Only presence, no config value or unverified YAML structure.
        g.fact(path,cat.upper()+"_FILE",1,g.files[path]["lines"],extractor="path-inventory")
        g.files[path]["status"]="STRUCTURE_UNVERIFIED"


def decode(s):
    return base64.urlsafe_b64decode(s + "=" * (-len(s)%4)).decode()


def safe_parser_env():
    return {k:v for k,v in os.environ.items() if k.upper() not in {"JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH","NODE_OPTIONS","NODE_PATH"}}

def java_extract(g, files):
    if not files:
        return
    helper=Path(__file__).with_name("JavaSyntax.java")
    aliases={str(p): name for name,p in files}
    inp="".join(base64.urlsafe_b64encode(str(p).encode()).decode().rstrip("=")+"\n" for _,p in files)
    run=subprocess.run(["java","-Xmx768m",str(helper)],input=inp,text=True,encoding="utf-8",
                       capture_output=True,timeout=300,env=safe_parser_env())
    if run.returncode:
        raise RuntimeError("Java extractor failed (raw diagnostics withheld)")
    path=None
    for line in run.stdout.splitlines():
        p=line.split("\t")
        if p[0]=="FILE" and len(p)==3:
            path=aliases[decode(p[1])]
            g.files[path]["status"]=p[2]
            if p[2]=="PARSE_ERROR":
                g.issues.append({"path":path,"code":"JAVA_PARSE_ERROR"})
        elif p[0]=="FACT" and len(p)==9 and path:
            kind,first,last,start,end,symbol,owner,target=p[1:]
            g.fact(path,kind,int(first),int(last),decode(symbol),decode(target),decode(owner),
                   .4 if "UNRESOLVED" in kind or kind in ("EXTENDS","IMPLEMENTS","ANNOTATION","IMPORT") or kind.startswith("ROUTE_") else 1.0,
                   "jdk21-parse", (int(start),int(end)))
            if kind=="ANNOTATION":
                a=decode(target).split(".")[-1]
                extra={"Controller":"SPRING_BEAN_CANDIDATE","RestController":"SPRING_BEAN_CANDIDATE",
                       "Service":"SPRING_BEAN_CANDIDATE","Repository":"SPRING_BEAN_CANDIDATE",
                       "Component":"SPRING_BEAN_CANDIDATE","Bean":"SPRING_BEAN_CANDIDATE",
                       "Autowired":"SPRING_INJECTION_CANDIDATE","Qualifier":"SPRING_INJECTION_CANDIDATE",
                       "Transactional":"TRANSACTION_CANDIDATE","Test":"TEST_DECLARED",
                       "ParameterizedTest":"TEST_DECLARED","Entity":"ENTITY_CANDIDATE",
                       "RequestMapping":"HTTP_ROUTE_CANDIDATE","GetMapping":"HTTP_ROUTE_CANDIDATE",
                       "PostMapping":"HTTP_ROUTE_CANDIDATE","PutMapping":"HTTP_ROUTE_CANDIDATE",
                       "PatchMapping":"HTTP_ROUTE_CANDIDATE","DeleteMapping":"HTTP_ROUTE_CANDIDATE",
                       "PreAuthorize":"SECURITY_RULE_CANDIDATE"}.get(a)
                if extra:
                    g.fact(path,extra,int(first),int(last),decode(symbol),a,confidence=.5,extractor="jdk21-annotation",offsets=(int(start),int(end)))
        else:
            raise ValueError("invalid Java extractor protocol")


def ts_extract(g, files, root):
    if not files:
        return
    compiler=root/"frontend/node_modules/typescript/lib/typescript.js"
    if not compiler.is_file():
        for path,_ in files:
            g.files[path]["status"]="TYPESCRIPT_NOT_AVAILABLE"
        return
    helper=Path(__file__).with_name("typescript-syntax.cjs")
    inp=json.dumps([{"path":name,"file":str(p)} for name,p in files])
    run=subprocess.run(["node","--max-old-space-size=768",str(helper),str(root)],input=inp,text=True,
                       encoding="utf-8",capture_output=True,timeout=120,env=safe_parser_env())
    if run.returncode:
        raise RuntimeError("TypeScript extractor failed (raw diagnostics withheld)")
    seen=set()
    for line in run.stdout.splitlines():
        item=json.loads(line)
        path=item["path"]
        if path in seen or path not in dict(files):
            raise ValueError("invalid TypeScript response")
        seen.add(path);g.files[path]["status"]=item["status"]
        for f in item["facts"]:
            g.fact(path,f["kind"],f["first"],f["last"],f["symbol"],f["target"],
                   confidence=.4 if "UNRESOLVED" in f["kind"] else 1,extractor="typescript-parse")
    if len(seen)!=len(files):
        raise ValueError("incomplete TypeScript response")


def link(g):
    modules=collections.defaultdict(list)
    symbols=collections.defaultdict(list)
    for f in g.facts.values():
        if f["kind"]=="MAVEN_MODULE":
            modules[f["symbol"]].append(f["id"])
        if f["kind"] in ("TYPE","METHOD","FIELD"):
            symbols[(f["evidence"]["path"],f["symbol"])].append(f["id"])
    for f in list(g.facts.values()):
        if f["kind"]=="MAVEN_DECLARED" and len(modules[f["symbol"]])==len(modules[f["owner"]])==1:
            g.edge(modules[f["owner"]][0],modules[f["symbol"]][0],"DECLARED_DEPENDS_ON",f["id"])
        parents=symbols[(f["evidence"]["path"],f["owner"])]
        if len(parents)==1 and f["kind"] in ("TYPE","METHOD","FIELD") and parents[0]!=f["id"]:
            g.edge(parents[0],f["id"],"DECLARES_SYMBOL")


def route_candidates(snapshot):
    base=collections.defaultdict(list); routes=[]
    for fact in snapshot["facts"]:
        path=fact["evidence"]["path"]
        if fact["kind"]=="ROUTE_REQUESTMAPPING" and "#" not in fact["symbol"]:
            base[(path,fact["symbol"])].append(fact["target"])
    by_route=collections.defaultdict(list)
    for fact in snapshot["facts"]:
        method={"ROUTE_GETMAPPING":"GET","ROUTE_POSTMAPPING":"POST","ROUTE_PUTMAPPING":"PUT",
                "ROUTE_PATCHMAPPING":"PATCH","ROUTE_DELETEMAPPING":"DELETE"}.get(fact["kind"])
        if not method or "#" not in fact["symbol"]:continue
        owner=fact["symbol"].split("#",1)[0];path=fact["evidence"]["path"]
        prefixes=base.get((path,owner),[""])
        if len(prefixes)!=1:continue
        route=prefixes[0].rstrip("/")+"/"+fact["target"].lstrip("/")
        normalized=re.sub(r"\{[^{}]+\}","{}",route)
        row={"method":method,"path":route,"fact":fact["id"],"confidence":.5,"runtime":"UNVERIFIED"}
        routes.append(row);by_route[(method,normalized)].append(fact["id"])
    return {"routes":sorted(routes,key=lambda r:(r["method"],r["path"],r["fact"])),
            "collisionCandidates":[{"method":k[0],"shape":k[1],"facts":sorted(v)}
                                   for k,v in sorted(by_route.items()) if len(v)>1]}


def cycles(snapshot, max_nodes=10000):
    """Iterative Kosaraju on confirmed DECLARED dependencies; not effective Maven."""
    adjacency=collections.defaultdict(set); reverse=collections.defaultdict(set)
    for edge in snapshot["edges"]:
        if edge["kind"]=="DECLARED_DEPENDS_ON":
            a,b=edge["from"],edge["to"];adjacency[a].add(b);reverse[b].add(a)
    nodes=set(adjacency)|set(reverse)
    if len(nodes)>max_nodes:raise ValueError("SCC node limit exceeded")
    visited=set();order=[]
    for node in sorted(nodes):
        if node in visited:continue
        visited.add(node);stack=[(node,iter(sorted(adjacency[node])))]
        while stack:
            cur,it=stack[-1]
            nxt=next(it,None)
            if nxt is None:
                order.append(cur);stack.pop()
            elif nxt not in visited:
                visited.add(nxt);stack.append((nxt,iter(sorted(adjacency[nxt]))))
    visited.clear();result=[]
    for node in reversed(order):
        if node in visited:continue
        component=[];stack=[node];visited.add(node)
        while stack:
            cur=stack.pop();component.append(cur)
            for nxt in sorted(reverse[cur]-visited):
                visited.add(nxt);stack.append(nxt)
        if len(component)>1 or node in adjacency[node]:
            result.append(sorted(component))
    return sorted(result)


def affected(snapshot, start, max_depth=8, max_nodes=1000):
    if not 0 <= max_depth <= 32 or not 1 <= max_nodes <= 10000:
        raise ValueError("invalid traversal limits")
    if start not in {f["id"] for f in snapshot["facts"]}:
        raise ValueError("unknown start")
    reverse=collections.defaultdict(set)
    for e in snapshot["edges"]:
        if e["kind"]=="DECLARED_DEPENDS_ON":
            reverse[e["to"]].add(e["from"])
    seen={start}; queue=collections.deque([(start,0)]); truncated=False
    while queue:
        cur,depth=queue.popleft()
        for src in sorted(reverse[cur]-seen):
            if depth==max_depth or len(seen)==max_nodes:
                truncated=True;continue
            seen.add(src);queue.append((src,depth+1))
    return {"start":start,"affected":sorted(seen-{start}),"truncated":truncated,
            "basis":"declared Maven dependencies only"}


def extract(root, revision, enable_ts=False):
    g=Graph(revision)
    selected=tracked(root,revision)
    total=0
    with tempfile.TemporaryDirectory(prefix="ukg03-private-") as work:
        java=[];ts=[]
        # Blobs, not worktree files; no repository code is run.
        for i,(path,oid,cat) in enumerate(selected):
            size=int(git(root,"cat-file","-s",oid))
            if size>LIMIT_BYTES:
                g.issues.append({"path":path,"code":"SOURCE_LIMIT"});continue
            total+=size
            if total>LIMIT_TOTAL:
                raise ValueError("source total limit exceeded")
            raw=git(root,"cat-file","blob",oid)
            if len(raw)!=size or hashlib.sha1(("blob "+str(size)+"\0").encode()+raw).hexdigest()!=oid:
                raise ValueError("blob integrity mismatch")
            if not g.file(path,oid,cat,raw):
                continue
            try:
                if cat in ("java","ts"):
                    target=Path(work)/str(i)/PurePosixPath(path).name
                    target.parent.mkdir();target.write_bytes(raw)
                    (java if cat=="java" else ts).append((path,target))
                elif cat=="pom":
                    maven(g,path,raw)
                else:
                    try:
                        lexical(g,path,raw,cat)
                    except Exception as exc:
                        if exc.__class__.__module__.startswith("yaml."):
                            raise ValueError("invalid YAML") from None
                        raise
            except (ValueError,SyntaxError,ET.ParseError,UnicodeError):
                g.files[path]["status"]="PARSE_ERROR";g.issues.append({"path":path,"code":"PARSE_ERROR"})
        print(f"UKG-03 inventory: {len(g.files)} files; Java syntax: {len(java)}; TS: {len(ts)}",flush=True)
        java_extract(g,java)
        if enable_ts:
            ts_extract(g,ts,root)
        else:
            for path,_ in ts:g.files[path]["status"]="TYPESCRIPT_DISABLED"
    link(g)
    return g.snapshot()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root",type=Path,default=ROOT)
    parser.add_argument("--commit",required=True)
    parser.add_argument("--typescript",action="store_true",help="explicitly trust locally installed TS compiler")
    parser.add_argument("--output",type=Path,help="private NEW file; do not share or commit")
    args=parser.parse_args()
    root=args.root.resolve()
    data=extract(root,args.commit,args.typescript)
    if args.output:
        # No automatic publication. Windows ACL not validated, so decline export there.
        if os.name!="posix":
            raise ValueError("private export requires POSIX owner-only permissions; Windows ACL not implemented")
        dest=args.output.absolute()
        if dest.is_relative_to(root) or dest.parent.resolve()!=dest.parent or dest.parent.stat().st_mode & 0o077:
            raise ValueError("output must be outside repository in an owner-only directory")
        fd=os.open(dest,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
        with os.fdopen(fd,"w",encoding="utf-8") as out:
            json.dump(data,out,ensure_ascii=True,sort_keys=True,separators=(",",":"))
    print(json.dumps({"commit":data["commit"],"files":len(data["files"]),"facts":len(data["facts"]),
                      "edges":len(data["edges"]),"status":dict(collections.Counter(f["status"] for f in data["files"].values())),
                      "issues":len(data["issues"]),"declaredCycles":len(cycles(data)),
                      "routeCandidates":len(route_candidates(data)["routes"]),"gate":"PARTIAL_NO_GO"},sort_keys=True))

if __name__=="__main__":
    main()

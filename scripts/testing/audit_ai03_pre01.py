#!/usr/bin/env python3
"""Read-only declared Maven graph and source-path inventory for PRE-01.
Never imports or executes application code, reads .env, contacts network, or logs source text.
This is a lexical candidate-site inventory, not runtime call-graph/authorization proof.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
EXPECTED = set("agent-contracts agents ai-capabilities ai-runtime analysis assembly audit automation builder casefile config contract crawler document feasibility finance geo globalization identity integration-neshan intelligence knowledge market-intelligence material monitoring notification owner persian-intelligence property quality regulation risk scenario sensitivity shared-kernel urban-planning web-bff app".split())
PATTERNS = {
    "sdk-reference": re.compile(r"dev\.langchain4j|ChatLanguageModel|StreamingChatModel|EmbeddingModel|ScoringModel"),
    "gateway-provider-call": re.compile(r"AiGateway|AiModelProvider|AiModelRegistry|AiCapabilityPort|\.generate\s*\(|\.chat\s*\("),
    "embedding-reranking": re.compile(r"EmbeddingPort|RerankingPort|\.embed(?:All)?\s*\(|\.rerank\s*\("),
    "http-transport": re.compile(r"RestClient|WebClient|HttpClient|OkHttp|URLConnection|https?://"),
    "management-workflow": re.compile(r"AiPlayground|AiAdmin|OllamaProcessManager|KnowledgeAi|WorkflowExecutor|AgentBus|Phase06FakeAiModelProvider"),
}

def sha(raw): return hashlib.sha256(raw).hexdigest()

def read(path, limit=2*1024*1024):
    if path.is_symlink() or path.stat().st_size>limit: raise ValueError(f"Unsafe/oversized input: {path.name}")
    raw=path.read_bytes()
    return raw

def xml(path):
    raw=read(path)
    if b"<!DOCTYPE" in raw.upper() or b"<!ENTITY" in raw.upper(): raise ValueError("Unsafe POM")
    return ET.fromstring(raw),raw

def closure(graph, n, active=()):
    if n in active: raise ValueError("Dependency cycle: "+" -> ".join(active+(n,)))
    result=set()
    for child in graph[n]:
        if child not in graph: raise ValueError("Unregistered internal dependency: "+child)
        result.add(child); result.update(closure(graph,child,active+(n,)))
    return result

def audit(root,stage):
    backend=root/"backend"
    parent,parent_bytes=xml(backend/"pom.xml")
    registered=[x.text for x in parent.findall("m:modules/m:module",NS)]
    expected_paths={"app" if n=="app" else "modules/"+n for n in EXPECTED}
    if len(registered)!=38 or set(registered)!=expected_paths: raise ValueError("Maven reactor inventory differs from reviewed 38 modules")
    discovered={p.parent.name for p in (backend/"modules").glob("*/pom.xml")}
    if discovered != EXPECTED-{"app"}: raise ValueError("Module directory/POM mismatch")
    graph={}; rows={}; all_sites=[]; artifacts={}
    for n in sorted(EXPECTED):
        base=backend/("app" if n=="app" else "modules/"+n)
        pom,raw=xml(base/"pom.xml")
        artifact=pom.findtext("m:artifactId",namespaces=NS)
        if artifact!="sakhtyar-"+n or artifact in artifacts: raise ValueError("Unexpected artifact identity: "+n)
        artifacts[artifact]=n
        deps=[]; internal=[]
        for d in pom.findall("m:dependencies/m:dependency",NS):
            g=d.findtext("m:groupId",namespaces=NS); a=d.findtext("m:artifactId",namespaces=NS); scope=d.findtext("m:scope",default="compile",namespaces=NS)
            deps.append({"group":g,"artifact":a,"scope":scope})
            if g=="com.sakhtyar":
                if not a or not a.startswith("sakhtyar-"): raise ValueError("Invalid internal artifact: "+n)
                internal.append(a.removeprefix("sakhtyar-"))
        graph[n]=internal
        if n in {"agent-contracts","ai-capabilities"}:
            production=[(x["group"],x["artifact"]) for x in deps if x["scope"]!="test"]
            expected=[] if n=="agent-contracts" or stage=="A" else [("com.sakhtyar","sakhtyar-agent-contracts")]
            if sorted(production)!=expected: raise ValueError("New infrastructure dependency violation: "+n)
        permitted={"agent-contracts"} if stage=="PRE03" and n=="agents" else set()
        if n not in {"agent-contracts","ai-capabilities"} and (set(internal)&{"agent-contracts","ai-capabilities"})-permitted: raise ValueError("Unexpected new runtime wiring: "+n)
        if n!="ai-runtime" and any((d["group"] or "").startswith("dev.langchain4j") for d in deps): raise ValueError("SDK dependency outside ai-runtime: "+n)
        files=[]; controllers=[]; services=[]; tools=[]; packages=set()
        for scope in ("main","test"):
            folder=base/"src"/scope
            if not folder.exists(): continue
            for path in sorted(folder.rglob("*")):
                if path.is_symlink(): raise ValueError("Unexpected symlink in source inventory")
                if not path.is_file() or path.suffix not in (".java",".xsd"): continue
                rawfile=read(path); rel=path.relative_to(root).as_posix()
                files.append({"path":rel,"sha256":sha(rawfile),"scope":scope})
                if path.suffix!=".java": continue
                source=rawfile.decode("utf-8-sig",errors="strict")
                if scope=="main":
                    match=re.search(r"(?m)^\s*package\s+([\w.]+)\s*;",source)
                    if match: packages.add(match.group(1))
                    if re.search(r"@(?:RestController|Controller)\b",source): controllers.append(rel)
                    if re.search(r"@(?:Service|Component|Repository)\b",source): services.append(rel)
                    if "AgentTool" in source or path.stem.endswith("Tool"): tools.append(rel)
                    if n in {"agent-contracts","ai-capabilities"} and re.search(r"(?m)^\s*import\s+(?:org\.springframework|dev\.langchain4j|jakarta\.persistence|java\.net|java\.sql)\.",source): raise ValueError("New infrastructure forbidden import: "+rel)
                    for i,line in enumerate(source.splitlines(),1):
                        matches=[tag for tag,pat in PATTERNS.items() if pat.search(line)]
                        if matches: all_sites.append({"path":rel,"line":i,"categories":matches})
        rows[n]={"pom":(base/"pom.xml").relative_to(root).as_posix(),"pomSha256":sha(raw),"artifact":artifact,"dependencies":deps,"packages":sorted(packages),"controllers":controllers,"servicesOrComponents":services,"agentTools":tools,"files":files}
    for n in graph:
        rows[n]["directInternal"]=graph[n]
        rows[n]["transitiveInternal"]=sorted(closure(graph,n))
    # Compare declared graph to reviewed exact POM-derived graph, plus one explicit new edge.
    reviewed=json.loads(read(root/"docs/architecture/ai03-pre01-module-graph.json"))
    for n in graph:
        expected=reviewed["modules"][n]["directInternal" if stage=="A" else "candidateDirectInternal"]
        if stage=="PRE03" and n=="agents": expected=list(expected)+["agent-contracts"]
        if sorted(graph[n])!=sorted(expected): raise ValueError("Declared graph differs from review: "+n)
    return {"scope":"declared Maven graph and lexical source candidates only; not effective Maven/runtime reachability/ACL proof","stage":stage,"childModules":len(graph),"parentPomSha256":sha(parent_bytes),"directInternalEdges":sum(map(len,graph.values())),"modules":rows,"candidateCallSites":all_sites}

def main():
    parser=argparse.ArgumentParser();parser.add_argument("--root",type=Path,required=True);parser.add_argument("--stage",choices=["A","B","C","PRE03"],required=True);parser.add_argument("--report",type=Path,required=True);args=parser.parse_args()
    root=args.root.resolve(strict=True); dest=args.report.resolve()
    if dest==root or root in dest.parents: raise ValueError("Report must be outside source snapshot")
    result=audit(root,args.stage)
    dest.parent.mkdir(parents=True,exist_ok=True);dest.write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(f"[PASS] Stage {args.stage}: {result['childModules']} child modules; {result['directInternalEdges']} declared edges; acyclic; {len(result['candidateCallSites'])} lexical candidate sites (not runtime proof).")
if __name__=="__main__": main()

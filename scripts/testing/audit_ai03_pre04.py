#!/usr/bin/env python3
"""Read-only PRE04 source boundary evidence; never a runtime or full Business E2E proof."""
import argparse
from collections import Counter
import json
from pathlib import Path
SENSITIVE={"sdk-reference","gateway-provider-call","embedding-reranking","http-transport"}
AGENTS="backend/modules/agents/src/main/java/com/sakhtyar/agents/"
AUDIT="backend/modules/audit/src/main/java/com/sakhtyar/audit/application/"
REVIEWED={AGENTS+x for x in ("core/AgentBus.java","core/AgentExecutionContext.java","core/AgentExecutionScope.java","core/AgentTraceContext.java","core/AgentAuditMetadata.java","core/AgentMeters.java","api/AgentController.java","api/ContractInspectorController.java","provider/AiGateway.java","input/PersianInputGateway.java")}|{AUDIT+"AuditPayloadSanitizer.java"}
def read(path):
    if path.stat().st_size>64*1024*1024: raise ValueError("Inventory too large")
    return json.loads(path.read_text(encoding="utf-8"))
def compare(before,after):
    for inventory in (before,after):
        if inventory["stage"]!="PRE03" or inventory["childModules"]!=38: raise ValueError("Unexpected source inventory identity")
    if before["directInternalEdges"]!=after["directInternalEdges"]: raise ValueError("Internal edge count changed")
    if before["modules"].keys()!=after["modules"].keys(): raise ValueError("Module inventory changed")
    for n in before["modules"]:
        x,y=before["modules"][n],after["modules"][n]
        if x["directInternal"]!=y["directInternal"] or x["transitiveInternal"]!=y["transitiveInternal"]: raise ValueError("Dependency graph changed: "+n)
        if n!="agents" and x["pomSha256"]!=y["pomSha256"]: raise ValueError("Unexpected POM change: "+n)
        if n=="agents":
            add=[d for d in y["dependencies"] if d not in x["dependencies"]]
            if add!=[{"group":"io.micrometer","artifact":"micrometer-core","scope":"compile"}] or any(d not in y["dependencies"] for d in x["dependencies"]): raise ValueError("Unexpected agents dependency delta")
    if before["parentPomSha256"]!=after["parentPomSha256"]: raise ValueError("Parent changed")
    def sources(i):return {x["path"]:x["sha256"] for m in i["modules"].values() for x in m["files"] if x["scope"]=="main"}
    a,b=sources(before),sources(after);changed={p for p in a.keys()|b.keys() if a.get(p)!=b.get(p)}
    if changed!=REVIEWED:raise ValueError("Unexpected production source delta: "+str(sorted(changed^REVIEWED)))
    if any(p not in b for p in a):raise ValueError("Production source removed")
    def sensitive(i):return Counter((x["path"],tag) for x in i["candidateCallSites"] for tag in x["categories"] if tag in SENSITIVE)
    increased=sensitive(after)-sensitive(before)
    if increased:raise ValueError("New sensitive lexical references: "+str(sorted(increased)))
    return {"scope":"declared Maven graph and reviewed main Java/XSD inventory only, not runtime or full business parity","childModules":38,"internalEdges":after["directInternalEdges"],"changedMainSources":sorted(changed),"unchangedMainSources":len(a.keys()&b.keys())-len([p for p in changed if p in a]),"newSensitiveReferences":0,"businessServicesChanged":False}
def main():
    p=argparse.ArgumentParser();p.add_argument("--before",type=Path,required=True);p.add_argument("--after",type=Path,required=True);p.add_argument("--report",type=Path,required=True);args=p.parse_args()
    r=compare(read(args.before),read(args.after));args.report.write_text(json.dumps(r,indent=2)+"\n",encoding="utf-8");print("[PASS] Reviewed PRE04 source delta; unchanged business sources, internal graph and sensitive lexical counts.")
if __name__=="__main__":main()

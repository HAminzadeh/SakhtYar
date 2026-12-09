#!/usr/bin/env python3
"""Count-only comparison of PRE-01 source inventories; not a bytecode or runtime proof."""
import argparse
from collections import Counter
import json
from pathlib import Path

SENSITIVE={"sdk-reference","gateway-provider-call","embedding-reranking","http-transport"}

def read(path):
    if path.stat().st_size>64*1024*1024: raise ValueError("Inventory exceeds bound")
    return json.loads(path.read_text(encoding="utf-8"))

def compare(before,after):
    if before["stage"]!="C" or after["stage"]!="PRE03" or before["childModules"]!=38 or after["childModules"]!=38:
        raise ValueError("Unexpected reviewed inventory identity")
    if after["directInternalEdges"]!=before["directInternalEdges"]+1: raise ValueError("Unexpected internal dependency count")
    def sensitive(rows):
        return Counter((row["path"],tag) for row in rows["candidateCallSites"] for tag in row["categories"] if tag in SENSITIVE)
    increased=sensitive(after)-sensitive(before)
    if increased: raise ValueError("New sensitive lexical references: "+str(sorted(increased)))
    return {"scope":"declared graph and lexical reference counts only; NOT call-graph, authorization or egress proof", "modules":38,"additionalInternalEdges":1,"newSensitiveReferences":0,"beforeSites":len(before["candidateCallSites"]),"afterSites":len(after["candidateCallSites"])}

def main():
    p=argparse.ArgumentParser();p.add_argument("--before",type=Path,required=True);p.add_argument("--after",type=Path,required=True);p.add_argument("--report",type=Path,required=True);a=p.parse_args()
    r=compare(read(a.before),read(a.after));a.report.write_text(json.dumps(r,indent=2)+"\n",encoding="utf-8");print("[PASS] No increase in sensitive lexical references; 38 child modules; one reviewed new dependency.")
if __name__=="__main__": main()

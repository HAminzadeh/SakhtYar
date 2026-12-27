"""Consolidated UKG-01 completion evidence (offline by default).

No REAL data access, no product service changes, no feature activation.
--apply authorizes only disposable synthetic Docker exercises.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tarfile
import time
from datetime import datetime, timezone
import ukg01 as policy

ROOT=Path(__file__).resolve().parents[2]

def check(ok, name):
    if not ok:
        raise RuntimeError(name)

def catalog(root):
    p=policy.read_json(root/"scripts/database/runtime_privileges.reviewed.json")
    i=policy.read_json(root/"docs/architecture/ukg-01/inventory.json")
    entries=i["catalog"]
    check(p["reviewed"] is True and p["role"]=="sakhtyar_runtime","Policy identity")
    check(len(entries)==len(p["objects"])==i["privilegeObjects"],"Catalog count drift")
    check(len({x["object"] for x in entries})==len(entries),"Catalog duplicate")
    for x in entries:
        e=p["objects"].get(x["object"])
        check(e is not None and x["consumer"]==p["role"] and x["decision"]==e["decision"]
              and x["privileges"]==e["privileges"],"Catalog policy drift")
    drift=[]
    for e in i["evidence"]:
        rel=e["path"]; path=(root/rel).resolve()
        check(path.is_relative_to(root.resolve()),"Invalid inventory path")
        if not path.is_file() or e["gitBlobSha1"] not in policy.git_blob(path):
            drift.append(rel)
    return {"status":"PASS","scope":"SOURCE_POLICY_ALIGNMENT_ONLY","objects":len(entries),
            "classification_review_pending":sum(x["classification"]=="RESTRICTED_UNTIL_REVIEW" for x in entries),
            "baseline_evidence_drift":drift,"live_ownership_acl":"NOT_RUN"}

def archive_integrity(path, expected):
    check(re.fullmatch("[a-f0-9]{64}",expected or ""),"Expected trusted SHA256 required")
    from ukg01_runtime_acl import verify_private
    path=verify_private(path)
    check(path.is_file() and path.stat().st_size>0,"Archive missing")
    size=path.stat().st_size
    check(size<=8*1024**3,"Archive exceeds inspection limit")
    check(policy.digest(path)==expected,"Archive digest mismatch")
    seen=set();files=0;total=0
    with tarfile.open(path,"r:") as tar:
        for member in tar:
            check(len(seen)<100000,"Archive entries limit")
            raw=member.name
            name=PurePosixPath(raw)
            check(not name.is_absolute() and ".." not in name.parts and "\\" not in raw and ":" not in raw,"Unsafe archive path")
            check((member.isfile() or member.isdir()) and not member.mode & 0o7000,"Unsafe archive entry")
            key=str(name)
            check(key not in seen,"Duplicate archive entry")
            seen.add(key)
            if member.isfile():
                files+=1;total+=member.size
                check(total<=8*1024**3,"Archive expansion limit")
                stream=tar.extractfile(member)
                check(stream is not None,"Unreadable archive member")
                with stream:
                    while stream.read(1024*1024): pass
    check(files>0 and policy.digest(path)==expected,"Empty or changed archive")
    return {"status":"PASS","scope":"RAW_GRAPH_ARCHIVE_INTEGRITY_ONLY","sha256":expected,"files":files,
            "bytes":size,"restore":"NOT_RUN"}

def offline(root):
    p=subprocess.run([sys.executable,"-B","-m","unittest","discover","-s","tests/ukg","-v"],
                     cwd=root,capture_output=True,text=True,timeout=300)
    out=p.stdout+p.stderr
    print(out,end="")
    m=re.search(r"Ran (\d+) tests?",out)
    check(p.returncode==0 and m and int(m.group(1))>=92 and re.search(r"(?m)^OK\s*$",out),"Regression failed or skipped")
    return {"status":"PASS","count":int(m.group(1))}

def main():
    a=argparse.ArgumentParser(description=__doc__)
    a.add_argument("--apply",action="store_true",help="Run synthetic PostgreSQL and Neo4j recovery fixtures")
    a.add_argument("--postgres-only",action="store_true",help="Run only PostgreSQL synthetic fixture; do not rerun Neo4j")
    a.add_argument("--postgres-image",help="Explicit approved local sha256 image ID")
    a.add_argument("--graph-archive",type=Path)
    a.add_argument("--archive-sha256")
    a.add_argument("--restore-graph-archive",action="store_true",help="Restore only to a new offline disposable graph volume")
    args=a.parse_args()
    if args.apply and not re.fullmatch(r"sha256:[a-f0-9]{64}",args.postgres_image or ""):
        a.error("--apply requires --postgres-image sha256:<64 hex>")
    if args.postgres_only and (not args.apply or args.graph_archive or args.archive_sha256 or args.restore_graph_archive):
        a.error("--postgres-only requires --apply and excludes graph archive arguments")
    if bool(args.graph_archive)!=bool(args.archive_sha256):
        a.error("Archive path and trusted SHA256 must be supplied together")
    if args.restore_graph_archive and not (args.apply and args.graph_archive):
        a.error("--restore-graph-archive requires --apply and verified archive arguments")
    checks={}
    report={"scope":"UKG-01-COMPLETION","started":datetime.now(timezone.utc).isoformat(),
            "checks":checks,"overall":"PARTIAL_NO_GO","source_gate":"NO_GO","synthetic_gate":"NOT_RUN","postgres_gate":"NOT_RUN",
            "mandatory_unverified":["REAL effective ownership and ACL / RLS","product worker integration and physical egress",
            "real archive source baseline, original roles and restore equivalence","approved encrypted retention and RPO/RTO",
            "complete current CI/release and DBA acceptance"]}
    def run(name,fn):
        print("RUN "+name,flush=True)
        started=time.monotonic()
        try: checks[name]=fn()
        except Exception as e:
            checks[name]={"status":"BLOCKED","error":str(e) if type(e) is RuntimeError else type(e).__name__}
        checks[name]["elapsed_seconds"]=round(time.monotonic()-started,2)
        print(name+": "+checks[name]["status"],flush=True)
    run("offline",lambda:offline(ROOT))
    run("source_catalog",lambda:catalog(ROOT))
    if args.graph_archive: run("graph_archive",lambda:archive_integrity(args.graph_archive,args.archive_sha256))
    else: checks["graph_archive"]={"status":"NOT_RUN"}
    if all(checks[k]["status"]=="PASS" for k in ("offline","source_catalog")):
        report["source_gate"]="GO"
        if args.apply:
            from ukg01_test_isolation import smoke
            run("synthetic_postgres",lambda:smoke(args.postgres_image))
            report["postgres_gate"]="GO" if checks["synthetic_postgres"]["status"]=="PASS" else "NO_GO"
            if args.postgres_only:
                report["synthetic_gate"]="PARTIAL" if report["postgres_gate"]=="GO" else "NO_GO"
            else:
                from ukg01_graph_recovery import smoke as graph_smoke
                run("synthetic_neo4j",lambda:graph_smoke(ROOT))
                report["synthetic_gate"]="GO" if all(checks[k]["status"]=="PASS" for k in ("synthetic_postgres","synthetic_neo4j")) else "NO_GO"
    if args.restore_graph_archive and report["source_gate"]=="GO" and checks["graph_archive"]["status"]=="PASS":
        from ukg01_archive_clone import restore
        run("graph_archive_clone",lambda:restore(ROOT,args.graph_archive,args.archive_sha256))
    checks.setdefault("graph_archive_clone",{"status":"NOT_RUN"})
    for k in ("synthetic_postgres","synthetic_neo4j"): checks.setdefault(k,{"status":"NOT_RUN"})
    report["finished"]=datetime.now(timezone.utc).isoformat()
    print(json.dumps(report,indent=2))
    print("SOURCE_GATE="+report["source_gate"]+"; POSTGRES_GATE="+report["postgres_gate"]+"; SYNTHETIC_GATE="+report["synthetic_gate"]+"; UKG-01=PARTIAL_NO_GO")
    requested_gate=report["postgres_gate"] if args.postgres_only else report["synthetic_gate"]
    return 0 if report["source_gate"]=="GO" and (not args.apply or requested_gate=="GO") and checks["graph_archive"]["status"]!="BLOCKED" and (not args.restore_graph_archive or checks["graph_archive_clone"]["status"]=="PASS") else 2

if __name__=="__main__":
    sys.exit(main())

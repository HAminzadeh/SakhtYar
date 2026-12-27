"""UKG-01 A-G acceptance runner. Read-only/preflight by default; no service startup."""
from __future__ import annotations
import argparse, json, os, re, shutil, subprocess, sys
from datetime import datetime, timezone
from pathlib import Path

from ukg01_auto import private_root, load_config, verify_private_acl
from ukg01_runtime_acl import verify_private
import local_graph_bootstrap as graph

def run(args, timeout=30, env=None):
    return subprocess.run(args, env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          text=True, timeout=timeout, check=True)

def result(code, status, detail):
    return {"id": code, "status": status, "detail": detail}

def check_image(image):
    if not re.fullmatch(r"(?:docker\.io/library/)?neo4j:[\w.-]+@sha256:[0-9a-f]{64}", image or ""):
        return result("A", "BLOCKED", "UKG01_NEO4J_IMAGE must be a pinned Neo4j digest")
    try:
        data=json.loads(run(["docker","image","inspect",image]).stdout)[0]
        expected=image.split("@",1)[1]
        ok=any(x in ("neo4j@"+expected, "docker.io/library/neo4j@"+expected) for x in data.get("RepoDigests",[]))
        return result("A","PASS" if ok else "BLOCKED","Image exists; RepoDigest "+("matches" if ok else "does not prove requested digest"))
    except Exception as e:
        return result("A","BLOCKED",f"Docker image inspection failed: {type(e).__name__}")

def check_private(env, repo):
    p=Path(env.get("UKG01_KNOWLEDGE_AUTH_FILE",""))
    tls=Path(env.get("UKG01_KNOWLEDGE_TLS_DIR",""))
    if not p.is_absolute() or not p.is_file() or not tls.is_absolute() or not tls.is_dir():
        return result("B","BLOCKED","External auth file and TLS directory must exist")
    try:
        rp=repo.resolve(); ap=p.resolve(); tp=tls.resolve()
        if rp==ap or rp in ap.parents or rp==tp or rp in tp.parents:
            return result("B","BLOCKED","Private material must be outside repository")
        for name in ("private.key","public.crt"):
            f=tp/name
            if not f.is_file() or f.is_symlink() or f.stat().st_size==0:
                return result("B","BLOCKED",f"Missing/invalid TLS file: {name}")
        graph.settings(repo.resolve(), env)
        for item in (p.parent, p, tls, tls/"private.key", tls/"public.crt"):
            verify_private(item)
        return result("B","PASS","Private material owner and explicit access rules verified; privileged OS administrators may still take ownership")
    except Exception as e:
        return result("B","BLOCKED",f"Private material check failed: {type(e).__name__}")

def check_compose(repo, env):
    compose=repo/"deploy/ukg01/compose.knowledge.yml"
    if not compose.is_file(): return result("C","BLOCKED","Knowledge Compose file missing")
    try:
        graph.verify_local_context(env)
        run(["docker","compose","-p","sakhtyar-ukg01-knowledge","-f",str(compose),"config","--quiet"], env=env)
        return result("C","PASS","Local Docker context and Compose syntax validated; no container started")
    except Exception as e:
        return result("C","BLOCKED",f"Docker/Compose preflight failed: {type(e).__name__}")

def check_connectivity(env=None):
    env = os.environ if env is None else env
    try:
        graph.verify_local_context(env)
        ids=run(["docker","ps","-q","--filter","label=com.docker.compose.project="+graph.PROJECT,"--filter","label=com.docker.compose.service=knowledge-graph"], env=env).stdout.split()
        if len(ids)!=1:
            return result("D","NOT_RUN","Expected exactly one existing UKG-01 knowledge container; no startup attempted")
        image=env["UKG01_NEO4J_IMAGE"]
        expected=json.loads(run(["docker","image","inspect",image],env=env).stdout)[0]["Id"]
        info=json.loads(run(["docker","inspect",ids[0]],env=env).stdout)[0]
        if info["Image"] != expected or not graph.private_graph_binding(info) or info["Config"]["Labels"].get("com.docker.compose.project") != graph.PROJECT:
            return result("D","BLOCKED","Container identity mismatch")
        graph.authenticated_probe(ids[0],env,attempts=1)
        return result("D","PASS","Internal authenticated encrypted Bolt query succeeded; host proxy and CA trust unverified")
    except Exception as e:
        return result("D","BLOCKED",f"Authenticated graph probe failed: {type(e).__name__}")

def check_archive(archive):
    if not archive: return result("E","NOT_RUN","No PostgreSQL archive supplied")
    p=Path(archive)
    if not p.is_file() or p.is_symlink(): return result("E","BLOCKED","Archive missing or symlink")
    try:
        graph.verify_local_context(os.environ)
        graph.archive_check(p, "sakhtyar-local-db-1")
        return result("E","PARTIAL","Archive catalog inspected only; no restore performed")
    except Exception as e:
        return result("E","BLOCKED",f"pg_restore catalog check failed: {type(e).__name__}")

def check_logging(repo, env=None):
    p=repo/"scripts/ukg/local_graph_bootstrap.py"
    if not p.is_file(): return result("F","BLOCKED","Bootstrap source missing")
    if env is not None:
        try:
            log=Path(env["UKG01_PRIVATE_DIR"])/"startup.json"
            verify_private_acl(log)
            record=json.loads(log.read_text(encoding="utf-8"))
            if record["schema"] == 1 and record["image"] == env["UKG01_NEO4J_IMAGE"] and record["status"] == "AUTHENTICATED_QUERY_PASS_CA_TRUST_UNVERIFIED":
                return result("F","PASS","Persistent structured successful startup record exists")
        except (OSError, ValueError, KeyError, RuntimeError, subprocess.SubprocessError):
            pass
    source=p.read_text(encoding="utf-8")
    markers=("print('[UKG local]","BLOCKED:")
    ok=all(x in source for x in markers)
    return result("F","PARTIAL" if ok else "BLOCKED","Fixed status/error messages exist; structured persistent startup log is not yet proven")

def check_tests(repo):
    try:
        r=run([sys.executable,"-B","-m","unittest","discover","-s",str(repo/"tests/ukg"),"-v"],timeout=180)
        match=re.search(r"Ran (\d+) tests?", r.stderr+r.stdout)
        count=int(match.group(1)) if match else 0
        return result("G","PASS" if count else "BLOCKED",f"{count} tests executed")
    except subprocess.CalledProcessError as e:
        return result("G","FAIL",(e.stderr or e.stdout)[-1200:])
    except Exception as e:
        return result("G","BLOCKED",f"Test discovery failed: {type(e).__name__}")

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("--root",required=True,type=Path)
    ap.add_argument("--archive")
    ap.add_argument("--report",default="docs/architecture/ukg-01/AUTO-ACCEPTANCE-REPORT.json")
    args=ap.parse_args()
    root=args.root.resolve()
    env=dict(os.environ)
    private=Path(env.get("UKG01_PRIVATE_DIR",str(private_root()))).absolute()
    env.setdefault("UKG01_PRIVATE_DIR",str(private))
    env.setdefault("UKG01_KNOWLEDGE_AUTH_FILE",str(private/"knowledge.auth"))
    env.setdefault("UKG01_KNOWLEDGE_TLS_DIR",str(private/"tls"))
    try:
        env["UKG01_NEO4J_IMAGE"]=load_config(root/"config/ukg01/approved-images.json")
        graph.verify_local_context(env)
    except Exception as exc:
        print("BLOCKED: configuration or local Docker context: "+type(exc).__name__)
        return 2
    checks=[
        check_image(env.get("UKG01_NEO4J_IMAGE","")),
        check_private(env,root),
        check_compose(root,env),
        check_connectivity(env),
        check_archive(args.archive),
        check_logging(root,env),
        check_tests(root)
    ]
    report={"phase":"UKG-01-AUTO","generatedAt":datetime.now(timezone.utc).isoformat(),
            "mode":"READ_ONLY_NO_STARTUP_NO_RESTORE","checks":checks,
            "overall":"GO" if all(x["status"]=="PASS" for x in checks) else "PARTIAL_NO_GO"}
    target=root/args.report
    target.parent.mkdir(parents=True,exist_ok=True)
    target.write_text(json.dumps(report,indent=2,ensure_ascii=False)+"\n",encoding="utf-8")
    for x in checks: print(f'{x["id"]}: {x["status"]} - {x["detail"]}')
    print(f'OVERALL: {report["overall"]}; report={target}')
    return 0 if report["overall"]=="GO" else 2

if __name__=="__main__": raise SystemExit(main())

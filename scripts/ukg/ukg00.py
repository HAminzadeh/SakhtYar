"""Read-only, offline UKG-00 baseline inventory and delivery-contract checks.
No dependency installation, Git mutation, database access or runtime activation.
Python 3.12+; standard library only.
"""
import argparse
import hashlib
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path, PurePosixPath

BASE = "ff43f80a6fd52bfd3e69c169b49ef9b4df0dbbc3"
REMOTE = re.compile(r"(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)HAminzadeh/SakhtYar(?:\.git)?/?", re.I)
SHA = re.compile(r"[0-9a-f]{64}")
OID = re.compile(r"[0-9a-f]{40}")
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
STATUSES = {"COMPLETE", "REUSABLE", "PARTIAL", "MISSING", "INCOMPATIBLE", "UNVERIFIED", "BLOCKED"}

class GateError(ValueError):
    pass

def require(test, message):
    if not test:
        raise GateError(message)

def git(root, *args):
    try:
        proc = subprocess.run(["git", "-C", str(root), *args], check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=60)
    except (OSError, subprocess.SubprocessError) as exc:
        raise GateError("Git read failed: " + args[0]) from exc
    return proc.stdout

def decode(data):
    return data.decode("utf-8", errors="strict")

def head_info(root, expected, branch):
    require(OID.fullmatch(expected), "expected commit must be a full Git SHA")
    root = Path(decode(git(root, "rev-parse", "--show-toplevel")).strip()).resolve()
    actual = decode(git(root, "rev-parse", "HEAD")).strip()
    require(actual == expected, "HEAD differs from expected commit")
    require(decode(git(root, "symbolic-ref", "--short", "HEAD")).strip() == branch, "wrong branch")
    require(REMOTE.fullmatch(decode(git(root, "remote", "get-url", "origin")).strip()),
            "unexpected origin")
    return root, {"commit": actual, "tree": decode(git(root, "rev-parse", "HEAD^{tree}")).strip(),
                  "commitTime": decode(git(root, "show", "-s", "--format=%cI", actual)).strip(),
                  "branch": branch, "remote": "https://github.com/HAminzadeh/SakhtYar"}

def tree_entries(root, commit):
    rows = []
    for line in git(root, "ls-tree", "-r", "-z", "--full-tree", commit).split(b"\0"):
        if not line:
            continue
        meta, name = line.split(b"\t", 1)
        mode, kind, oid = decode(meta).split()
        rows.append({"path": decode(name), "mode": mode, "type": kind, "sha": oid})
    return sorted(rows, key=lambda x: x["path"])

def file_hash(data):
    return hashlib.sha256(data).hexdigest()

def validate_path(path):
    require(isinstance(path, str) and path and not path.startswith("/") and "\\" not in path
            and ":" not in path and not any(ord(c) < 32 or c in '<>"|?*' for c in path),
            "invalid path")
    parts = path.split("/")
    require(all(p not in ("", ".", "..") and not p.endswith((" ", "."))
                and p.casefold() != ".git"
                and not re.fullmatch(r"(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?", p, re.I)
                for p in parts), "unsafe Windows path")
    require(PurePosixPath(path).as_posix() == path, "noncanonical path")
    return path

def dag(graph):
    visiting, done = set(), set()
    def visit(node):
        require(node in graph, "unknown dependency: " + node)
        require(node not in visiting, "dependency cycle at " + node)
        if node in done:
            return
        visiting.add(node)
        for dep in graph[node]:
            visit(dep)
        visiting.remove(node)
        done.add(node)
    for node in sorted(graph):
        visit(node)

def pom_graph(read):
    parent = ET.fromstring(read("backend/pom.xml"))
    modules = [e.text for e in parent.findall("m:modules/m:module", NS)]
    poms = {}
    artifact_to_module = {}
    for location in modules:
        path = "backend/" + location + "/pom.xml"
        doc = ET.fromstring(read(path))
        key = location.removeprefix("modules/")
        artifact = doc.findtext("m:artifactId", namespaces=NS)
        require(artifact and artifact not in artifact_to_module, "duplicate/missing artifact")
        artifact_to_module[artifact] = key
        poms[key] = (path, doc)
    graph = {}
    details = {}
    for key, (path, doc) in poms.items():
        edges = []
        for dep in doc.findall("m:dependencies/m:dependency", NS):
            artifact = dep.findtext("m:artifactId", namespaces=NS)
            group = dep.findtext("m:groupId", namespaces=NS)
            if group == "com.sakhtyar":
                require(artifact in artifact_to_module, "unresolved internal artifact: " + str(artifact))
                edges.append(artifact_to_module[artifact])
        graph[key] = sorted(set(edges))
        details[key] = {"pom": path, "sha256": file_hash(read(path)), "dependsOn": graph[key]}
    dag(graph)
    return details

def catalog(entries, graph):
    """Path-level candidate inventory, NOT proof of endpoint reachability or acceptance."""
    names = [e["path"] for e in entries if e["type"] == "blob"]
    evidence = {e["path"]: e["sha"] for e in entries if e["type"] == "blob"}
    result = []
    for module, data in sorted(graph.items()):
        prefix = data["pom"].removesuffix("pom.xml")
        paths = [p for p in names if p.startswith(prefix)]
        java = [p for p in paths if "/src/main/java/" in p and p.endswith(".java")]
        apis = [p for p in java if p.endswith("Controller.java")]
        tests = [p for p in paths if "/src/test/" in p and p.endswith((".java", ".xml"))]
        result.append({"id": "MODULE-" + module.upper(), "owner": module, "status": "UNVERIFIED",
                       "reason": "Git path evidence only; inspect implementation and execute acceptance tests",
                       "evidence": {"path": data["pom"], "gitBlob": evidence[data["pom"]]},
                       "candidateSymbols": sorted(java)[:8], "candidateApis": sorted(apis),
                       "candidateTests": sorted(tests), "sourceCount": len(java)})
    return result

def inventory(root, expected, branch):
    root, info = head_info(root, expected, branch)
    entries = tree_entries(root, expected)
    read = lambda path: git(root, "show", expected + ":" + path)
    graph = pom_graph(read)
    return {"schemaVersion": "1.0", "baseline": info, "trackedFiles": len(entries),
            "inventory": entries, "declaredModules": graph, "capabilityCandidates": catalog(entries, graph),
            "scope": "tracked Git objects only; effective POM, working tree and runtime acceptance are separate"}

def validate_manifest(m, root=None):
    require(isinstance(m, dict) and m.get("schemaVersion") == "1.0" and m.get("phase") == "UKG-00"
            and m.get("branch") == "v2" and OID.fullmatch(str(m.get("baseCommit", "")))
            and isinstance(m.get("version"), str) and bool(m["version"]), "invalid manifest header")
    require(isinstance(m.get("tests"), list) and all(isinstance(t, dict) for t in m["tests"])
            and isinstance(m.get("dependencies"), list) and all(isinstance(x, str) for x in m["dependencies"]),
            "invalid tests/dependencies")
    rows = m.get("files")
    require(isinstance(rows, list) and rows, "empty manifest")
    seen = set()
    for row in rows:
        path = validate_path(row.get("path"))
        require(path.casefold() not in seen, "duplicate/case-colliding path")
        seen.add(path.casefold())
        op = row.get("operation")
        require(op in ("add", "replace"), "delete/unknown operation prohibited")
        require((op == "add" and row.get("beforeSha256") is None) or
                (op == "replace" and SHA.fullmatch(str(row.get("beforeSha256", "")))), "invalid preimage")
        require(SHA.fullmatch(str(row.get("afterSha256", ""))) and type(row.get("size")) is int
                and row["size"] >= 0, "invalid postimage")
        if root is not None:
            base = Path(root).resolve()
            p = base / path
            require(p.resolve().is_relative_to(base) and p.is_file() and
                    not any(q.is_symlink() for q in [p, *p.parents] if q != base), "unsafe/missing payload")
            require(p.stat().st_size == row["size"] and file_hash(p.read_bytes()) == row["afterSha256"],
                    "payload mismatch: " + path)
    return True

def validate_evidence(item, known_paths):
    require(re.fullmatch(r"[A-Z][A-Z0-9-]{2,79}", str(item.get("id", ""))), "invalid stable ID")
    require(item.get("status") in STATUSES and bool(item.get("owner")), "missing status/owner")
    ev = item.get("evidence", [])
    require(isinstance(ev, list) and ev, "evidence required")
    require(all(e.get("path") in known_paths and e.get("gitBlob") == known_paths[e["path"]]
                for e in ev), "evidence must bind to pinned blob")
    require(item.get("confidence") in ("PATH_ONLY", "SOURCE_REVIEWED", "TEST_EXECUTED"), "confidence required")
    require(item["status"] != "COMPLETE" or item["confidence"] == "TEST_EXECUTED", "unproved completion")

def validate_roadmap(doc, known_paths):
    rows = doc.get("phases", [])
    ids = [row.get("id") for row in rows]
    require(len(ids) == len(set(ids)) and set(ids) == {f"UKG-{i:02}" for i in range(20)},
            "roadmap must contain exactly the 20 phase IDs")
    graph = {}
    for row in rows:
        validate_evidence(row, known_paths)
        deps = row.get("requires", [])
        require(isinstance(deps, list) and len(deps) == len(set(deps)), "invalid dependencies")
        graph[row["id"]] = deps
    dag(graph)
    return True

def check_tools():
    checks = [
        (["git", "--version"], r"git version (?:2\.[3-9]\d|[3-9]\.\d+)"),
        (["java", "-version"], r'(?:openjdk|java) version "21(?:\.|")'),
        (["mvn", "-version"], r"Apache Maven (?:3\.[89]|[4-9]\.)"),
        (["node", "--version"], r"v(?:2[4-9]|[3-9]\d)\."),
    ]
    require(sys.version_info >= (3, 12), "Python 3.12+ required")
    for args, pattern in checks:
        try:
            p = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=20, check=True)
        except (OSError, subprocess.SubprocessError) as exc:
            raise GateError("tool unavailable: " + args[0]) from exc
        require(re.search(pattern, decode(p.stdout)), "unsupported tool: " + args[0])

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)
    inv = sub.add_parser("inventory")
    inv.add_argument("--repository", required=True)
    inv.add_argument("--expected-head", default=BASE)
    inv.add_argument("--branch", default="v2")
    inv.add_argument("--output", required=True)
    inv.add_argument("--check-tools", action="store_true")
    val = sub.add_parser("validate-manifest")
    val.add_argument("--manifest", required=True)
    val.add_argument("--payload", required=True)
    args = parser.parse_args()
    try:
        if args.cmd == "inventory":
            if args.check_tools:
                check_tools()
            doc = inventory(args.repository, args.expected_head, args.branch)
            with Path(args.output).open("x", encoding="utf-8", newline="\n") as out:
                json.dump(doc, out, sort_keys=True, ensure_ascii=False, indent=2)
                out.write("\n")
        else:
            validate_manifest(json.loads(Path(args.manifest).read_text(encoding="utf-8")), args.payload)
        print("UKG-00 offline gate: PASS")
        return 0
    except (GateError, OSError, UnicodeError, ET.ParseError, KeyError, TypeError) as exc:
        print("UKG-00 offline gate: BLOCKED: " + str(exc), file=sys.stderr)
        return 1

if __name__ == "__main__":
    sys.exit(main())

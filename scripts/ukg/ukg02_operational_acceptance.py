"""UKG-02 operational gate. Only disposable, uniquely named Docker resources are mutated."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET

import local_graph_bootstrap as graph
import ukg01_runtime_final as runtime
import ukg01_bolt_proxy as proxy
import ukg02_guard as guard
import ukg02_local_reconcile as reconcile
from ukg01_runtime_acl import require, verify_private, verify_material

CHECKS = (
    "isolated_fresh_provisioning", "isolated_idempotency", "concurrency",
    "isolated_unhealthy", "stopped_graph_recovery", "stopped_proxy_recovery",
    "positive_live_tls", "negative_tls", "isolated_cleanup",
    "python_regression", "maven_reactor", "final_security_review",
)
BASE_GRAPH, BASE_PROXY = graph.PROJECT, proxy.PROJECT
BASE_PORT = runtime.PORT
HERE = Path(__file__).resolve().parent
SCRIPT = Path(__file__).resolve()
HEALTH_ORIGINAL = '''      test: ["CMD-SHELL", "bash -c 'exec 3<>/dev/tcp/127.0.0.1/7687'"]'''
# Marker is tied to PID 1's start tick, not to an arbitrary sleep or a mocked
# Docker response. It fails the real Docker healthcheck until a real restart.
HEALTH_FIXTURE = '''      test: ["CMD-SHELL", "test ! -f /tmp/ukg02-health-fault || test \\"$$(cat /tmp/ukg02-health-fault)\\" != \\"$$(cut -d ' ' -f 22 /proc/1/stat)\\" && bash -c 'exec 3<>/dev/tcp/127.0.0.1/7687'"]'''
# Use an unambiguous shell group for the AND condition.
HEALTH_FIXTURE = HEALTH_FIXTURE.replace("test ! -f", "( test ! -f").replace(" && bash", " ) && bash")


def log(message):
    print("[UKG-02] " + message, flush=True)


def utc():
    return datetime.now(timezone.utc).isoformat()


def atomic_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name(path.name + "." + uuid.uuid4().hex + ".tmp")
    try:
        temp.write_text(json.dumps(data, indent=2), encoding="utf-8")
        os.replace(temp, path)
    finally:
        temp.unlink(missing_ok=True)


def wait_until(predicate, seconds, label, interval=2):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if predicate():
            return
        log("Waiting for " + label)
        time.sleep(interval)
    raise RuntimeError(label + " timed out")


def names(token):
    require(re.fullmatch(r"[a-f0-9]{32}", token), "Invalid fixture token")
    return "sakhtyar-ukg02-test-" + token + "-graph", "sakhtyar-ukg02-test-" + token + "-proxy"


def docker_raw(*args, timeout=60):
    return runtime.docker(os.environ, *args, timeout=timeout)


def capture_context():
    graph.verify_local_context(os.environ)
    name = docker_raw("context", "show").decode().strip()
    endpoint = runtime.obj(os.environ, "context", "inspect", name)["Endpoints"]["docker"]["Host"]
    daemon = docker_raw("info", "--format", "{{.ID}}").decode().strip()
    require(bool(daemon) and daemon != "<no value>", "Docker daemon identity absent")
    return {"name": name, "endpoint": endpoint, "daemon": daemon}


def pin_context(context):
    """Pin all actual Docker calls to the selected local context, even if GUI switches."""
    require(capture_context() == context, "Docker context/daemon changed")
    old_runtime, old_graph = runtime.run, graph.run

    def pinned(args):
        argv = [str(x) for x in args]
        if Path(argv[0]).name.lower() in ("docker", "docker.exe"):
            argv[1:1] = ["--context", context["name"]]
        return argv

    def runtime_run(args, *a, **kw):
        return old_runtime(pinned(args), *a, **kw)

    def graph_run(args, *a, **kw):
        return old_graph(pinned(args), *a, **kw)

    runtime.run, graph.run = runtime_run, graph_run


def check_pinned(context):
    # Check via pinned calls after pin_context(), including the daemon identity.
    require(capture_context() == context, "Pinned Docker daemon changed")


def prepare(source, sandbox, token, port):
    root = sandbox / "repo"
    for rel in ("deploy/ukg01/compose.knowledge.yml", "deploy/ukg01/compose.bolt-proxy.yml",
                "scripts/ukg/BoltRelay.java", "config/ukg01/approved-images.json"):
        target = root / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source / rel, target)
    subprocess.run(["git", "init", "-q", "-b", "v2", str(root)], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30)
    runtime.check_root(root)  # Original reviewed Compose hashes remain unchanged.
    gp, pp = names(token)
    original = (root / "deploy/ukg01/compose.knowledge.yml").read_text(encoding="utf-8")
    require(original.count(HEALTH_ORIGINAL) == 1, "Healthcheck fixture anchor changed")
    fixture = original.replace(BASE_GRAPH, gp).replace(HEALTH_ORIGINAL, HEALTH_FIXTURE)
    fixture = fixture.replace("interval: 10s", "interval: 5s").replace("retries: 12", "retries: 3")
    (sandbox / "graph.yml").write_text(fixture, encoding="utf-8")
    original = (root / "deploy/ukg01/compose.bolt-proxy.yml").read_text(encoding="utf-8")
    require(original.count("127.0.0.1:17687:7687") == 1, "Proxy port fixture anchor changed")
    (sandbox / "proxy.yml").write_text(original.replace(BASE_GRAPH, gp).replace(BASE_PROXY, pp)
                                     .replace("127.0.0.1:17687:7687", f"127.0.0.1:{port}:7687"),
                                     encoding="utf-8")
    return root


def configure(sandbox, token, port):
    gp, pp = names(token)
    require(1024 < port <= 65535 and port != BASE_PORT, "Unsafe fixture port")
    graph.PROJECT = gp
    runtime.VOLUME, runtime.NETWORK, runtime.PORT = gp + "_graph_data", gp + "_knowledge_private", port
    proxy.PROJECT, proxy.ACCESS, proxy.PRIVATE = pp, pp + "_proxy_access", runtime.NETWORK
    proxy.EXPECTED = {"7687/tcp": [{"HostIp": "127.0.0.1", "HostPort": str(port)}]}
    runtime.compose = lambda root: ["compose", "-p", gp, "-f", str(sandbox / "graph.yml")]
    proxy.compose = lambda root: ["compose", "-p", pp, "-f", str(sandbox / "proxy.yml")]


def scoped_ids(project):
    return docker_raw("ps", "-aq", "--no-trunc", "--filter",
                      "label=com.docker.compose.project=" + project).decode().split()


def worker(sandbox, token, port, role):
    verify_private(sandbox)
    context = json.loads((sandbox / "context.json").read_text(encoding="utf-8"))
    pin_context(context)
    configure(sandbox, token, port)
    root = sandbox / "repo"
    private = sandbox / ("private" if role != "contender" else "contender-private")
    try:
        with guard.guarded(root, private):
            if role == "contender":
                raise RuntimeError("Contender incorrectly acquired lock")
            if role == "owner":
                (sandbox / "lock-held").touch(exist_ok=False)
                wait_until(lambda: (sandbox / "release-owner").is_file(), 180, "concurrency release")
            result = reconcile.reconcile(root, private)
            runtime.write_report(private / "ukg02-local-runtime.json", result)
            return 0
    except guard.LockBusy:
        if role == "contender" and not private.exists():
            log("Concurrent process rejected by actual project lock")
            return 37
        raise


def worker_command(sandbox, token, port, role):
    return [sys.executable, "-B", str(SCRIPT), "--worker", role,
            "--sandbox", str(sandbox), "--token", token, "--port", str(port)]


def run_worker(sandbox, token, port):
    subprocess.run(worker_command(sandbox, token, port, "reconcile"), check=True, timeout=1200)
    return report_for(sandbox)


def report_for(sandbox):
    p = sandbox / "private" / "ukg02-local-runtime.json"
    verify_private(p)
    result = json.loads(p.read_text(encoding="utf-8"))
    require(result["status"] == "READY" and len(result["checks"]) == 9
            and all(v == "PASS" for v in result["checks"].values()), "Runtime postconditions failed")
    return result


def same_identity(before, after):
    for k in ("graph_container_id", "proxy_container_id", "graph_volume", "tls_peer_sha256", "image"):
        require(before[k] == after[k], "Fixture identity changed: " + k)
    require(before["timestamp"] != after["timestamp"], "Stale reconcile report")


def validate_fixture(sandbox, baseline):
    env = runtime.build_env(sandbox / "repo", sandbox / "private")
    expected = runtime.expected_image(env)
    info = runtime.validate_runtime(sandbox / "repo", env, expected)
    cid, pid = baseline["graph_container_id"], baseline["proxy_container_id"]
    require(info["Id"] == cid and scoped_ids(graph.PROJECT) == [cid]
            and scoped_ids(proxy.PROJECT) == [pid], "Unexpected fixture container IDs")
    require(info["HostConfig"].get("PortBindings") in (None, {}), "Graph port published")
    runtime.assert_exclusive_volume(env, cid)
    pi = runtime.obj(env, "inspect", pid)
    proxy.validate(runtime, pi, expected)
    proxy.peers(runtime, env, cid, pid)
    verify_material(sandbox / "private", sandbox / "repo")
    return info


def synthetic_query(sandbox, baseline, query):
    validate_fixture(sandbox, baseline)
    # Only the disposable container gets a synthetic marker; no production graph writes.
    output = docker_raw("exec", baseline["graph_container_id"], "sh", "-ec",
                        'auth=$(cat /run/secrets/knowledge_auth); export NEO4J_USERNAME=${auth%%/*}; '
                        'export NEO4J_PASSWORD=${auth#*/}; exec cypher-shell --address bolt+ssc://localhost:7687 "$1"',
                        "ukg02-test", query, timeout=60)
    return output.decode().split()


def tls_probe(port, cert, hostname, reject=False):
    ctx = ssl.create_default_context(cafile=str(cert)) if cert else ssl.create_default_context()
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=5) as conn:
            with ctx.wrap_socket(conn, server_hostname=hostname) as peer:
                require(not reject, "Unexpected TLS acceptance")
                return peer.version()
    except ssl.SSLCertVerificationError:
        require(reject, "Unexpected TLS certificate rejection")
        return "CERTIFICATE_REJECTED"


def cleanup(context, sandbox, token):
    check_pinned(context)
    gp, pp = names(token)
    require((graph.PROJECT, proxy.PROJECT) == (gp, pp), "Cleanup scope mismatch")
    env = os.environ
    # Delete only uniquely labeled fixture service containers and exact fixture
    # resources. No prune, no wildcard volumes, no production Compose down.
    for project, service in ((pp, proxy.SERVICE), (gp, runtime.SERVICE)):
        ids = scoped_ids(project)
        require(len(ids) <= 1, "Ambiguous cleanup container set")
        for cid in ids:
            require(runtime.CID.fullmatch(cid), "Invalid cleanup ID")
            info = runtime.obj(env, "inspect", cid)
            labels = info["Config"]["Labels"]
            require(info["Id"] == cid and labels.get("com.docker.compose.project") == project
                    and labels.get("com.docker.compose.service") == service, "Cleanup ownership mismatch")
            # Refuse removal if an unexpected named volume is mounted.
            for mount in info.get("Mounts", []):
                if mount.get("Type") == "volume":
                    name = mount.get("Name", "")
                    require(project == gp and (name == runtime.VOLUME or
                            mount.get("Destination") == "/logs" and re.fullmatch(r"[a-f0-9]{64}", name)),
                            "Unknown cleanup volume")
                if mount.get("Type") == "bind":
                    require(runtime.canonical_mount(mount["Source"]).startswith(
                        runtime.canonical_mount(sandbox) + "/"), "Nonfixture bind mount")
            docker_raw("rm", "-f", "-v", cid)
    for network, project, label in ((proxy.ACCESS, pp, "proxy_access"),
                                    (runtime.NETWORK, gp, "knowledge_private")):
        if network in docker_raw("network", "ls", "--format", "{{.Name}}").decode().splitlines():
            obj = runtime.obj(env, "network", "inspect", network)
            require(obj["Name"] == network and obj["Labels"].get("com.docker.compose.project") == project
                    and obj["Labels"].get("com.docker.compose.network") == label
                    and not obj.get("Containers"), "Unknown or occupied cleanup network")
            docker_raw("network", "rm", obj["Id"])
    if runtime.VOLUME in docker_raw("volume", "ls", "--format", "{{.Name}}").decode().splitlines():
        runtime.validate_volume(env)
        require(not docker_raw("ps", "-aq", "--filter", "volume=" + runtime.VOLUME).strip(),
                "Fixture volume still used")
        docker_raw("volume", "rm", runtime.VOLUME)
    guard.check_fresh(env)  # Prove no exact graph/proxy resources or port remain.


def main_inventory():
    return {p: sorted(scoped_ids(p)) for p in (BASE_GRAPH, BASE_PROXY)}


def maven_command(source):
    mvn = shutil.which("mvn.cmd") or shutil.which("mvn")
    require(mvn, "Maven executable not found")
    settings = source / "config/ukg01/maven-central.xml"
    return [mvn, "-B", "-gs", str(settings), "-s", str(settings), "-f", str(source / "backend/pom.xml")]


def java_acceptance(source, sandbox, port):
    private = sandbox / "private"
    wrong = sandbox / "wrong-tls"
    wrong.mkdir(mode=0o700)
    runtime.auto.secure_windows_acl(wrong)
    openssl = shutil.which("openssl")
    if not openssl and os.name == "nt":
        candidate = Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Git/mingw64/bin/openssl.exe"
        openssl = str(candidate) if candidate.is_file() else None
    require(openssl, "OpenSSL unavailable for explicit wrong-trust fixture")
    runtime.auto.ensure_tls(wrong, openssl)
    for path in (wrong / "private.key", wrong / "public.crt"):
        runtime.auto.secure_windows_acl(path)
        verify_private(path)
    cert = private / "tls/public.crt"
    require(runtime.sha(cert) != runtime.sha(wrong / "public.crt"), "Wrong certificate matches peer")
    tls_probe(port, cert, "127.0.0.1")
    require(tls_probe(port, wrong / "public.crt", "127.0.0.1", True) == "CERTIFICATE_REJECTED",
            "Wrong trust did not fail")
    require(tls_probe(port, cert, "ukg02-mismatch.invalid", True) == "CERTIFICATE_REJECTED",
            "Wrong hostname did not fail")
    tls_probe(port, cert, "127.0.0.1")
    env = dict(os.environ, UKG02_ISOLATED_JAVA_TEST="true", UKG02_FIXTURE_PORT=str(port),
               UKG02_FIXTURE_CERT=str(cert), UKG02_FIXTURE_WRONG_CERT=str(wrong / "public.crt"),
               UKG02_FIXTURE_AUTH=str(private / "knowledge.auth"))
    env.pop("MAVEN_ARGS", None)
    xml = source / "backend/modules/config/target/surefire-reports/TEST-com.sakhtyar.config.GraphTlsAcceptanceTest.xml"
    before = xml.stat().st_mtime_ns if xml.exists() else None
    subprocess.run(maven_command(source) + ["-pl", "modules/config",
                   "-Dtest=GraphTlsAcceptanceTest", "-DskipTests=false", "-Dmaven.test.skip=false", "test"], env=env, cwd=source, check=True, timeout=900)
    require(xml.is_file() and xml.stat().st_mtime_ns != before, "Fresh Java acceptance XML missing")
    cases = ET.parse(xml).getroot().findall("testcase")
    required = {"trustedDriverReadOnlyQuery", "driverRejectsUntrustedCertificate", "samePeerRejectsWrongHostname"}
    require({c.get("name") for c in cases} == required and len(cases) == len(required)
            and all(c.find(x) is None for c in cases for x in ("failure", "error", "skipped")),
            "Java acceptance tests missing, skipped or failed")


def isolated(source, result, mark):
    runtime.check_root(source)
    require(not any(k.startswith("COMPOSE_") for k in os.environ),
            "Remove COMPOSE_* overrides before isolated acceptance")
    context = capture_context()
    initial = main_inventory()
    pin_context(context)
    token = uuid.uuid4().hex
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    require(port != BASE_PORT, "Fixture port collides with production")
    sandbox = Path(tempfile.mkdtemp(prefix="sakhtyar-ukg02-acceptance-")).resolve()
    runtime.auto.secure_windows_acl(sandbox)
    verify_private(sandbox)
    result["sandbox"] = str(sandbox)
    result["fixture"] = {"token": token, "port": port, "context": context["name"]}
    atomic_json(sandbox / "context.json", context)
    runtime.auto.secure_windows_acl(sandbox / "context.json")
    verify_private(sandbox / "context.json")
    owner = None
    cleanup_allowed = False
    try:
        prepare(source, sandbox, token, port)
        configure(sandbox, token, port)
        guard.check_fresh(os.environ)
        cleanup_allowed = True
        result["stage"] = "isolated_fresh_provisioning"
        log("Fresh provisioning and real process contention")
        owner = subprocess.Popen(worker_command(sandbox, token, port, "owner"))
        def lock_held():
            require(owner.poll() is None, "Owner exited before acquiring lock")
            return (sandbox / "lock-held").is_file()
        wait_until(lock_held, 180, "owner lock")
        result["stage"] = "concurrency"
        contender = subprocess.run(worker_command(sandbox, token, port, "contender"), timeout=90)
        require(contender.returncode == 37 and not (sandbox / "contender-private").exists(),
                "Expected specific lock rejection before second private provisioning")
        result["stage"] = "isolated_fresh_provisioning"
        (sandbox / "release-owner").touch(exist_ok=False)
        require(owner.wait(timeout=1200) == 0, "Owner reconciliation failed")
        baseline = report_for(sandbox)
        require("provisioned-missing-graph-container" in baseline["recovery_actions"],
                "Fresh graph provisioning not observed")
        require(baseline["graph_volume"] == runtime.VOLUME and
                baseline["proxy_endpoint"] == f"127.0.0.1:{port}", "Fixture scope mismatch")
        validate_fixture(sandbox, baseline)
        require(synthetic_query(sandbox, baseline,
            "CREATE (:UKG02Acceptance {value: 42}) RETURN 1 AS marker") == ["marker", "1"],
            "Synthetic persistence marker failed")
        private = sandbox / "private"
        material = [private / name for name in ("knowledge.auth", "tls/private.key", "tls/public.crt")]
        material_hashes = [runtime.sha(p) for p in material]
        mark("isolated_fresh_provisioning")
        mark("concurrency")

        def preserved(label, before, expected_action=None):
            after = run_worker(sandbox, token, port)
            same_identity(before, after)
            validate_fixture(sandbox, after)
            require(synthetic_query(sandbox, after,
                "MATCH (n:UKG02Acceptance {value: 42}) RETURN count(n) AS marker") == ["marker", "1"],
                "Synthetic graph data was not preserved")
            if expected_action:
                require(expected_action in after["recovery_actions"], "Expected recovery action missing")
            return after

        result["stage"] = "isolated_idempotency"
        current = preserved("isolated_idempotency", baseline, "reused-healthy-graph-container")
        cid, pid = current["graph_container_id"], current["proxy_container_id"]
        # For idempotency, verify start timestamps through a second pass.
        times = [runtime.obj(os.environ, "inspect", i)["State"]["StartedAt"] for i in (cid, pid)]
        again = run_worker(sandbox, token, port)
        same_identity(current, again)
        require(times == [runtime.obj(os.environ, "inspect", i)["State"]["StartedAt"] for i in (cid, pid)],
                "Healthy reconcile restarted a container")
        current = again
        mark("isolated_idempotency")
        validate_fixture(sandbox, current)
        result["stage"] = "stopped_graph_recovery"
        docker_raw("stop", cid, timeout=120)
        current = preserved("stopped_graph_recovery", current, "started-existing-graph-container")
        mark("stopped_graph_recovery")
        validate_fixture(sandbox, current)
        result["stage"] = "stopped_proxy_recovery"
        docker_raw("stop", pid, timeout=60)
        current = preserved("stopped_proxy_recovery", current)
        mark("stopped_proxy_recovery")
        started = validate_fixture(sandbox, current)["State"]["StartedAt"]
        result["stage"] = "isolated_unhealthy"
        docker_raw("exec", cid, "sh", "-ec", "cut -d ' ' -f 22 /proc/1/stat > /tmp/ukg02-health-fault")
        wait_until(lambda: runtime.obj(os.environ, "inspect", cid)["State"]["Health"]["Status"] == "unhealthy",
                   160, "real Docker unhealthy state", 5)
        current = preserved("isolated_unhealthy", current, "restarted-unhealthy-graph-container")
        require(validate_fixture(sandbox, current)["State"]["StartedAt"] != started,
                "Docker did not actually restart unhealthy graph")
        mark("isolated_unhealthy")
        # A second private directory may not mint credentials for an existing graph.
        blocked_private = sandbox / "blocked-private"
        try:
            with guard.guarded(sandbox / "repo", blocked_private):
                raise AssertionError("Existing resources accepted with missing original credentials")
        except RuntimeError as exc:
            require(str(exc) == "Existing graph data requires original private material",
                    "Unexpected reason for existing-volume denial")
        require(not blocked_private.exists(), "Forbidden private credentials created")
        before_tls = [runtime.obj(os.environ, "inspect", i)["State"]["StartedAt"] for i in (cid, pid)]
        result["stage"] = "negative_tls"
        java_acceptance(source, sandbox, port)
        require(before_tls == [runtime.obj(os.environ, "inspect", i)["State"]["StartedAt"] for i in (cid, pid)],
                "TLS negative tests caused unexpected restart")
        mark("positive_live_tls")
        mark("negative_tls")
        validate_fixture(sandbox, current)
        require(material_hashes == [runtime.sha(p) for p in material], "Private material changed")
        result["evidence"] = {"initial": baseline, "final": current,
                              "missing_private_material_denied": True, "private_material_preserved": True,
                              "synthetic_data_preserved": True,
                              "unhealthy_restart_observed": True}
    finally:
        if owner and owner.poll() is None:
            owner.kill()
            owner.wait(timeout=15)
        if cleanup_allowed:
            try:
                cleanup(context, sandbox, token)
                require(main_inventory() == initial, "Existing production container identities changed")
                require(not guard.lock_path(sandbox / "private").exists(), "Fixture lock still present; manual review required")
                mark("isolated_cleanup")
            except Exception:
                result["checks"]["isolated_cleanup"] = "FAIL"
                raise
        else:
            log("Cleanup not attempted: no ownership proof")
    return sandbox


def regressions(source, result, mark):
    # Capture merged unittest streams; stderr is normal for unittest, not failure.
    import threading
    result["stage"] = "python_regression"
    lines = []
    cmd = [sys.executable, "-B", "-m", "unittest", "discover", "-s", "tests/ukg", "-v"]
    with subprocess.Popen(cmd, cwd=source, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, errors="replace", bufsize=1) as proc:
        def drain():
            for line in proc.stdout:
                print(line.rstrip(), flush=True)
                lines.append(line)
        th = threading.Thread(target=drain, daemon=True)
        th.start()
        try:
            code = proc.wait(timeout=600)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
            raise
        th.join(timeout=10)
        require(not th.is_alive(), "Python test output incomplete")
    output = "".join(lines)
    match = re.search(r"Ran (\d+) tests?", output)
    require(code == 0 and match and int(match.group(1)) >= 111 and re.search(r"(?m)^OK\s*$", output),
            "Full UKG Python suite failed, skipped or incomplete")
    result["python_tests"] = int(match.group(1))
    mark("python_regression")
    result["stage"] = "maven_reactor"
    env = {k: v for k, v in os.environ.items() if not k.startswith(("UKG_GRAPH_", "UKG02_FIXTURE_", "APP_UKG_GRAPH_"))
           and k not in ("UKG02_ISOLATED_JAVA_TEST", "MAVEN_ARGS")}
    # clean removes stale Surefire output; normal optional live tests may skip.
    subprocess.run(maven_command(source) + ["-DskipTests=false", "-Dmaven.test.skip=false", "clean", "test"], env=env, cwd=source, check=True, timeout=3600)
    xmls = list((source / "backend").rglob("target/surefire-reports/TEST-*.xml"))
    require(bool(xmls), "Fresh Maven test evidence missing")
    counts = dict(tests=0, failures=0, errors=0, skipped=0)
    modules = set()
    for xml in xmls:
        suite = ET.parse(xml).getroot()
        for k in counts:
            counts[k] += int(suite.get(k, 0))
        modules.add(str(xml.parents[2].relative_to(source)))
    require(counts["tests"] > counts["skipped"] and counts["failures"] == counts["errors"] == 0
            and len(modules) >= 2, "Maven regression evidence incomplete")
    result["maven"] = dict(counts, tested_modules=sorted(modules))
    mark("maven_reactor")


def acceptance(source, out):
    result = {"phase": "UKG-02", "schema": 2, "gate": "NO_GO", "started": utc(),
              "checks": dict.fromkeys(CHECKS, "NOT_RUN"), "errors": []}
    atomic_json(out, result)
    def mark(key):
        result["checks"][key] = "PASS"
        atomic_json(out, result)
        log(key + "=PASS")
    try:
        result["stage"] = "isolated_fresh_provisioning"
        sandbox = isolated(source, result, mark)
        regressions(source, result, mark)
        require(all(result["checks"][k] == "PASS" for k in CHECKS if k != "final_security_review"),
                "Required gate missing")
        result["stage"] = "final_security_review"
        runtime.check_root(source)
        require(all(result.get("evidence", {}).get(key) is True for key in
                    ("synthetic_data_preserved", "unhealthy_restart_observed",
                     "missing_private_material_denied", "private_material_preserved")),
                "Missing runtime security evidence")
        # This is automated acceptance, not a claim of independent penetration testing.
        shutil.rmtree(sandbox)
        mark("final_security_review")
        result["sandbox"] = None
        result["gate"] = "GO"
        result["stage"] = "complete"
        return 0
    except Exception as exc:
        # All runtime/docker errors are intentionally sanitized by repository helpers.
        # Avoid dumping command lines, environment, key or credential material.
        stage = result.get("stage")
        if stage in result["checks"] and result["checks"][stage] == "NOT_RUN":
            result["checks"][stage] = "FAIL"
        result["errors"].append({"stage": stage, "type": type(exc).__name__,
                                 "message": str(exc) if type(exc) is RuntimeError else "See console stage and exit status"})
        log("NO_GO: " + result["errors"][-1]["type"] + ": " + result["errors"][-1]["message"])
        return 2
    finally:
        result["finished"] = utc()
        atomic_json(out, result)
        log("GATE=" + result["gate"] + " REPORT=" + str(out))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path)
    parser.add_argument("--report", type=Path)
    parser.add_argument("--worker", choices=("owner", "contender", "reconcile"))
    parser.add_argument("--sandbox", type=Path)
    parser.add_argument("--token")
    parser.add_argument("--port", type=int)
    args = parser.parse_args()
    if args.worker:
        require(args.sandbox and args.token and args.port, "Worker fixture parameters required")
        try:
            return worker(args.sandbox.resolve(strict=True), args.token, args.port, args.worker)
        except Exception as exc:
            log("Worker failed: " + type(exc).__name__ + (": " + str(exc) if type(exc) is RuntimeError else ""))
            return 2
    require(args.root and args.report, "Explicit root/report required")
    return acceptance(args.root.resolve(strict=True), args.report.absolute())


if __name__ == "__main__":
    raise SystemExit(main())

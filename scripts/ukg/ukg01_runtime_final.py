"""Explicit local-only runtime acceptance; never targets PostgreSQL or writes graph data."""
from __future__ import annotations
import argparse
from datetime import datetime, timezone
import hashlib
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
import ukg01_auto as auto
from ukg01_runtime_acl import require, safe_path, verify_material, verify_private

SERVICE = "knowledge-graph"
VOLUME = graph.PROJECT + "_graph_data"
NETWORK = graph.PROJECT + "_knowledge_private"
PORT = 17687
APPROVED_COMPOSE_SHA256 = "2f7bf28054fd673058122ad52bd0c2a68396aadbb889c6e53f4d5fbb5b2df21e"
APPROVED_PROXY_SHA256 = "b4b84360d5fa14b21e3d48831e717b2d4d3946cc1afc23e197e12a5e593391e4"
CID = re.compile(r"[0-9a-f]{64}\Z")
TLS_ENV = {
    "NEO4J_AUTH_FILE": "/run/secrets/knowledge_auth",
    "NEO4J_server_http_enabled": "false", "NEO4J_server_https_enabled": "false",
    "NEO4J_server_bolt_tls__level": "REQUIRED",
    "NEO4J_dbms_ssl_policy_bolt_enabled": "true",
    "NEO4J_dbms_ssl_policy_bolt_base__directory": "/ssl/bolt",
    "NEO4J_dbms_ssl_policy_bolt_client__auth": "NONE",
}


def run(args, env, timeout=60, stdout=None, cwd=None):
    label = Path(str(args[0])).name
    started = time.monotonic()
    with subprocess.Popen([str(x) for x in args], env=env, cwd=cwd,
                          stdout=subprocess.PIPE if stdout is None else stdout,
                          stderr=subprocess.PIPE) as p:
        try:
            while True:
                left = timeout - (time.monotonic() - started)
                if left <= 0:
                    raise subprocess.TimeoutExpired(label, timeout)
                try:
                    output, _ = p.communicate(timeout=min(20, left))
                    break
                except subprocess.TimeoutExpired:
                    if time.monotonic() - started >= timeout:
                        raise
                    print(f"[runtime] {label} running; elapsed={int(time.monotonic()-started)}s", flush=True)
        except BaseException:
            p.kill()
            p.communicate()
            raise
        if p.returncode:
            raise RuntimeError(f"{label} exited {p.returncode}; output withheld")
        return output


def docker(env, *args, timeout=60, stdout=None):
    return run(["docker", *args], env, timeout, stdout)


def obj(env, *args):
    data = json.loads(docker(env, *args))
    require(isinstance(data, list) and len(data) == 1, "Docker identity ambiguous")
    return data[0]


def compose(root):
    return ["compose", "-p", graph.PROJECT, "-f", str(root / "deploy/ukg01/compose.knowledge.yml")]


def container_ids(root, env):
    ids = docker(env, *compose(root), "ps", "-a", "-q", SERVICE).decode().split()
    require(len(ids) <= 1 and all(CID.fullmatch(c) for c in ids), "Container identity ambiguous")
    return ids


def expected_image(env):
    image = env["UKG01_NEO4J_IMAGE"]
    data = obj(env, "image", "inspect", image)
    digest = image.split("@")[1]
    require(any(x in ("neo4j@" + digest, "docker.io/library/neo4j@" + digest)
                for x in data.get("RepoDigests", [])), "Approved image digest unproven")
    return data["Id"]


def canonical_mount(s):
    # Docker Desktop may represent a Windows drive as a Linux host mount.
    s = str(s).replace("\\", "/")
    m = re.fullmatch(r"/(?:run/desktop/mnt/host|host_mnt|mnt/host)/([A-Za-z])/(.*)", s)
    if m:
        s = m[1] + ":/" + m[2]
    return s.rstrip("/").lower() if re.match(r"^[A-Za-z]:/", s) else s.rstrip("/")


def validate_container(info, image_id, env, legacy=False):
    require(CID.fullmatch(info.get("Id", "")), "Invalid container ID")
    cfg = info["Config"]
    labels = cfg.get("Labels") or {}
    require(info["Image"] == image_id and labels.get("com.docker.compose.project") == graph.PROJECT
            and labels.get("com.docker.compose.service") == SERVICE, "Wrong graph container identity")
    host = info["HostConfig"]
    require(not host.get("Privileged") and not host.get("PublishAllPorts")
            and host.get("NetworkMode") == NETWORK and not host.get("PidMode")
            and not host.get("CapAdd") and not host.get("Devices"), "Unexpected container privileges/network")
    require(graph.private_graph_binding(info), "Graph must remain internal-only with no actual published port")
    if legacy:
        require(host.get("PortBindings") in (None, {}), "Not an unbound legacy container")
    settings = dict(x.split("=", 1) for x in cfg.get("Env", []) if "=" in x)
    require(all(settings.get(k) == v for k, v in TLS_ENV.items()), "TLS/auth configuration mismatch")
    mounts = info.get("Mounts", [])
    by_dest = {m["Destination"]: m for m in mounts}
    require(len(by_dest) == len(mounts) and set(by_dest) <=
            {"/data", "/ssl/bolt", "/run/secrets/knowledge_auth", "/logs"},
            "Unexpected mount")
    data = by_dest.get("/data", {})
    require(data.get("Type") == "volume" and data.get("Name") == VOLUME
            and data.get("RW") is True, "Wrong graph data volume")
    for dest, key in (("/ssl/bolt", "UKG01_KNOWLEDGE_TLS_DIR"),
                      ("/run/secrets/knowledge_auth", "UKG01_KNOWLEDGE_AUTH_FILE")):
        m = by_dest.get(dest, {})
        require(m.get("Type") == "bind" and m.get("RW") is False
                and canonical_mount(m.get("Source", "")) == canonical_mount(env[key]),
                "Wrong private material mount")
    if "/logs" in by_dest:
        m = by_dest["/logs"]
        require(m.get("Type") == "volume" and re.fullmatch(r"[a-f0-9]{64}", m.get("Name", "")),
                "Unexpected log volume")
    return data["Name"]


def validate_volume(env):
    v = obj(env, "volume", "inspect", VOLUME)
    labels = v.get("Labels") or {}
    require(v.get("Name") == VOLUME and v.get("Driver") == "local"
            and not v.get("Options") and labels.get("com.docker.compose.project") == graph.PROJECT
            and labels.get("com.docker.compose.volume") == "graph_data", "Unapproved graph volume")


def validate_network(env):
    n = obj(env, "network", "inspect", NETWORK)
    labels = n.get("Labels") or {}
    require(n.get("Name") == NETWORK and n.get("Internal") is True and n.get("Driver") == "bridge"
            and labels.get("com.docker.compose.project") == graph.PROJECT
            and labels.get("com.docker.compose.network") == "knowledge_private", "Unapproved graph network")


def validate_resources(env):
    validate_volume(env)
    validate_network(env)


def validate_empty_slot(env):
    volumes = docker(env, "volume", "ls", "--filter", "name=" + VOLUME,
                     "--format", "{{.Name}}").decode().splitlines()
    if VOLUME in volumes:
        validate_volume(env)
        users = docker(env, "ps", "-a", "--filter", "volume=" + VOLUME,
                       "--no-trunc", "-q").decode().split()
        require(not users, "Existing graph volume belongs to another container")
    networks = docker(env, "network", "ls", "--filter", "name=" + NETWORK,
                      "--format", "{{.Name}}").decode().splitlines()
    if NETWORK in networks:
        validate_network(env)
        n = obj(env, "network", "inspect", NETWORK)
        require(not n.get("Containers"), "Existing graph network has another container")


def validate_runtime(root, env, image_id, legacy=False):
    ids = container_ids(root, env)
    require(len(ids) == 1, "Expected exactly one graph container")
    info = obj(env, "inspect", ids[0])
    require(info["Id"] == ids[0], "Container identity changed")
    validate_container(info, image_id, env, legacy)
    validate_resources(env)
    return info


def build_env(root, private):
    verify_material(private, root)
    env = dict(os.environ, UKG01_PRIVATE_DIR=str(private),
               UKG01_NEO4J_IMAGE=auto.load_config(root / "config/ukg01/approved-images.json"),
               UKG01_KNOWLEDGE_AUTH_FILE=str(private / "knowledge.auth"),
               UKG01_KNOWLEDGE_TLS_DIR=str(private / "tls"))
    return graph.settings(root, env)


def ensure_private(root, private):
    require(".." not in private.parts and private.resolve() == private, "Noncanonical private path refused")
    # Existing material is never overwritten or silently weakened.
    if private.exists():
        verify_material(private, root)
        return
    require(root not in private.parents and root != private, "Private path inside repository")
    safe_path(private.parent) if private.parent.exists() else safe_path(next(p for p in private.parents if p.exists()))
    # Check first-run tooling before creating any private files.
    openssl = shutil.which("openssl")
    if not openssl and os.name == "nt":
        p = Path(os.environ.get("ProgramFiles", "C:/Program Files")) / "Git/mingw64/bin/openssl.exe"
        openssl = str(p) if p.is_file() else None
    require(openssl, "OpenSSL unavailable; install/approve it before first run")
    private.mkdir(parents=True, mode=0o700)
    auto.secure_windows_acl(private)
    verify_private(private)
    auth = Path(auto.provision_auth(private, root))
    auto.secure_windows_acl(auth)
    tls = private / "tls"
    tls.mkdir(mode=0o700)
    auto.secure_windows_acl(tls)
    auto.ensure_tls(tls, openssl)
    for p in (tls / "private.key", tls / "public.crt"):
        auto.secure_windows_acl(p)
    verify_material(private, root)


def sha(path):
    with path.open("rb") as f:
        h = hashlib.sha256()
        for block in iter(lambda: f.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def write_report(path, data):
    verify_private(path.parent)
    if path.exists() or path.is_symlink():
        verify_private(path)
    fd, tmp = tempfile.mkstemp(prefix=".runtime-", dir=path.parent)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2)
            f.flush()
            os.fsync(f.fileno())
        auto.secure_windows_acl(Path(tmp))
        verify_private(Path(tmp))
        os.replace(tmp, path)
        verify_private(path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def port_free():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        if os.name == "nt":
            s.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        s.bind(("127.0.0.1", PORT))


def assert_exclusive_volume(env, cid):
    ids = docker(env, "ps", "-a", "--filter", "volume=" + VOLUME, "--no-trunc", "-q").decode().split()
    require(set(ids) == {cid} and len(ids) == 1, "Graph volume has another consumer")


def trusted_tls(cert, attempts=30):
    ctx = ssl.create_default_context(cafile=str(cert))
    pin = hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text(encoding="ascii"))).hexdigest()
    for attempt in range(attempts):
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=3) as sock:
                with ctx.wrap_socket(sock, server_hostname="127.0.0.1") as peer:
                    actual = hashlib.sha256(peer.getpeercert(binary_form=True)).hexdigest()
                    require(actual == pin, "TLS peer certificate does not match approved certificate")
                    return {"peer_sha256": actual, "protocol": peer.version()}
        except (OSError, ssl.SSLError):
            if attempt + 1 == attempts:
                raise RuntimeError("Host TLS verification failed") from None
            time.sleep(2)


def java_probe(root, env, private, directory):
    tools = {name: shutil.which(name + ".cmd") or shutil.which(name) for name in ("mvn", "keytool")}
    require(all(tools.values()), "Maven/JDK keytool unavailable")
    cert = private / "tls/public.crt"
    before = sha(cert)
    trust = directory / "runtime-trust.p12"
    require(not trust.exists(), "TrustStore already exists")
    run([tools["keytool"], "-importcert", "-noprompt", "-alias", "ukg01-runtime",
         "-file", cert, "-keystore", trust, "-storetype", "PKCS12", "-storepass", "changeit"], env)
    auto.secure_windows_acl(trust)
    verify_private(trust)
    password = (private / "knowledge.auth").read_text(encoding="utf-8").strip().split("/", 1)[1]
    child = dict(env, UKG_GRAPH_LIVE_TEST="true", APP_UKG_GRAPH_ENABLED="true",
                 APP_UKG_GRAPH_URI="bolt+s://127.0.0.1:17687", APP_UKG_GRAPH_USERNAME="neo4j",
                 APP_UKG_GRAPH_PASSWORD=password)
    # Do not place graph credentials in arguments or report.
    report = root / "backend/modules/config/target/surefire-reports/TEST-com.sakhtyar.config.GraphConnectivityTest.xml"
    stamp = report.stat().st_mtime_ns if report.exists() else None
    argline = f'-Djavax.net.ssl.trustStore="{trust}" -Djavax.net.ssl.trustStorePassword=changeit -Djavax.net.ssl.trustStoreType=PKCS12'
    settings = root / "config/ukg01/maven-central.xml"
    try:
        run([tools["mvn"], "-B", "-gs", settings, "-s", settings, "-f", root / "backend/pom.xml",
             "-pl", "modules/config", "-Dtest=GraphConnectivityTest#liveWhenExplicitlyConfigured",
             "-DargLine=" + argline, "test"], child, timeout=900, cwd=root)
    finally:
        child.pop("APP_UKG_GRAPH_PASSWORD", None)
    require(report.is_file() and report.stat().st_mtime_ns != stamp, "Fresh Java test report missing")
    cases = ET.parse(report).getroot().findall("testcase")
    require(len(cases) == 1 and cases[0].get("name") == "liveWhenExplicitlyConfigured"
            and all(cases[0].find(x) is None for x in ("failure", "error", "skipped")),
            "Live Java test not passed")
    require(sha(cert) == before, "TLS certificate changed during test")
    return {"status": "PASS", "scope": "PERSISTENT_KNOWLEDGE_LOOPBACK", "certificate_sha256": before}


def regression(root, env):
    p = subprocess.run([sys.executable, "-B", "-m", "unittest", "discover", "-s",
                        str(root / "tests/ukg"), "-v"], env=env, cwd=root,
                       stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300, text=True)
    match = re.search(r"Ran (\d+) tests?", p.stderr + p.stdout)
    require(p.returncode == 0 and match and int(match.group(1)) >= 64
            and re.search(r"(?m)^OK\s*$", p.stderr + p.stdout), "Regression suite failed, skipped or empty")
    return {"passed": int(match.group(1)), "skipped": 0}


def check_root(root):
    actual = run(["git", "-C", root, "rev-parse", "--show-toplevel"], os.environ).decode().strip()
    require(Path(actual).resolve() == root, "Use actual repository root")
    require(run(["git", "-C", root, "branch", "--show-current"], os.environ).strip() == b"v2", "Expected branch v2")
    path = root / "deploy/ukg01/compose.knowledge.yml"
    require(hashlib.sha256(path.read_bytes().replace(b"\r\n",b"\n")).hexdigest()
            == APPROVED_COMPOSE_SHA256, "Knowledge Compose changed; review required")
    path = root / "deploy/ukg01/compose.bolt-proxy.yml"
    require(hashlib.sha256(path.read_bytes().replace(b"\r\n",b"\n")).hexdigest()
            == APPROVED_PROXY_SHA256, "Bolt proxy Compose changed; review required")


def _execute_locked(root, private, apply=False, transition=False):
    require(not transition, "Legacy recreation disabled by network fix; use --apply")
    import ukg01_bolt_proxy as proxy
    require(".." not in private.parts and private.resolve() == private, "Noncanonical private path refused")
    check_root(root)
    graph.verify_local_context(os.environ)
    if not apply:
        # Preview is strictly read-only; existing secrets are not generated here.
        if not private.exists():
            require(private != root and root not in private.parents, "Private directory inside repository")
            print("FIRST_RUN_REQUIRED: private material absent; --apply provisions it if tools are available")
            return 2
        env = build_env(root, private)
        image = expected_image(env)
        docker(env, *compose(root), "config", "--quiet")
        ids = container_ids(root, env)
        if ids:
            info = validate_runtime(root, env, image)
            existing_proxy = proxy.ids(sys.modules[__name__], root, env)
            if existing_proxy:
                pinfo = obj(env, "inspect", existing_proxy[0])
                proxy.validate(sys.modules[__name__], pinfo, image)
                proxy.peers(sys.modules[__name__], env, info["Id"] if info["State"]["Running"] else None,
                            existing_proxy[0] if pinfo["State"]["Running"] else None)
                print("EXISTING_PROXY_APPROVED")
            else:
                proxy.peers(sys.modules[__name__], env, info["Id"] if info["State"]["Running"] else None)
                port_free()
                print("PROXY_REQUIRED; graph preserved")
        else:
            validate_empty_slot(env)
            port_free()
            print("NO_CONTAINER")
        print("PREFLIGHT PASS; no writes/start/recreate")
        return 0
    ensure_private(root, private)
    env = build_env(root, private)
    # Single-run lock for this runner; never delete a foreign lock.
    lock = private / "runtime-final.lock"
    fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    os.close(fd)
    lock_identity = lock.stat()
    directory = None
    result = {"scope": "UKG-01-AUTO-RUNTIME-FINAL", "started": datetime.now(timezone.utc).isoformat(),
              "checks": {}, "runtime_gate": "NO_GO", "UKG-01": "PARTIAL_NO_GO"}
    try:
        auto.secure_windows_acl(lock)
        directory = private / ("runtime-" + uuid.uuid4().hex)
        directory.mkdir(mode=0o700)
        auto.secure_windows_acl(directory)
        verify_private(directory)
        report = directory / "report.json"
        def save():
            write_report(report, result)
        result["head"] = run(["git", "-C", root, "rev-parse", "HEAD"], env).decode().strip()
        result["checks"]["ACL"] = "PASS"
        save()
        print("ACL PASS; checking approved Docker image and Compose", flush=True)
        docker(env, *compose(root), "config", "--quiet")
        image = graph.ensure_image(graph.run, env["UKG01_NEO4J_IMAGE"], env,
                                   root / ".local/docker-images/ukg-neo4j")
        require(expected_image(env) == image, "Image identity mismatch")
        ids = container_ids(root, env)
        if ids:
            original = validate_runtime(root, env, image)["Id"]
        else:
            validate_empty_slot(env)
            original = None
        print("Checking existing standalone knowledge graph; no recreation...", flush=True)
        if original is None:
            graph.bootstrap(root, env)
        else:
            current = validate_runtime(root, env, image)
            require(current["State"]["Running"], "Existing graph is stopped; start verified graph separately")
            graph.authenticated_probe(original, env)
        first = validate_runtime(root, env, image)
        assert_exclusive_volume(env, first["Id"])
        require(first["State"]["Running"] and (original is None or original == first["Id"]), "Graph identity changed or not running")
        result["proxy"] = proxy.ensure(sys.modules[__name__], root, env, image, first["Id"])
        result["checks"]["PROXY"] = "PASS"
        result["checks"]["CONTAINER"] = "PASS"
        save()
        print("Checking trusted host TLS and Java read-only query...", flush=True)
        result["tls"] = trusted_tls(private / "tls/public.crt")
        result["checks"]["HOST_TLS"] = "PASS"
        result["java"] = java_probe(root, env, private, directory)
        require(validate_runtime(root, env, image)["Id"] == first["Id"], "Container changed during Java test")
        result["checks"]["JAVA"] = "PASS"
        save()
        print("Re-running no-recreate bootstrap to verify repeatability...", flush=True)
        graph.authenticated_probe(first["Id"], env)
        second = validate_runtime(root, env, image)
        require(second["Id"] == first["Id"] and second["State"]["Running"], "Repeat changed container identity")
        assert_exclusive_volume(env, second["Id"])
        second_proxy = proxy.ensure(sys.modules[__name__], root, env, image, second["Id"])
        require(second_proxy == result["proxy"], "Proxy repeat changed identity")
        require(trusted_tls(private / "tls/public.crt")["peer_sha256"] ==
                result["tls"]["peer_sha256"], "TLS peer changed")
        verify_material(private, root)
        result["checks"]["REPEAT"] = "PASS"
        result["container"] = second["Id"]
        result["volume"] = VOLUME
        result["checks"]["REGRESSION"] = "NOT_RUN"
        print("Running offline UKG regression suite...", flush=True)
        result["regression"] = regression(root, env)
        result["checks"]["REGRESSION"] = "PASS"
        result["runtime_gate"] = "GO"
        result["finished"] = datetime.now(timezone.utc).isoformat()
        save()
        print("RUNTIME_GATE=GO; overall UKG-01 remains PARTIAL_NO_GO")
        return 0
    except Exception as exc:
        result["error"] = str(exc) if type(exc) is RuntimeError else type(exc).__name__
        if directory is not None:
            write_report(directory / "report.json", result)
        print("BLOCKED:", result["error"], file=sys.stderr)
        return 2
    finally:
        if directory is not None:
            print("REPORT=" + str(directory / "report.json"))
        if lock.exists() and os.path.samestat(lock_identity, lock.stat()):
            lock.unlink()
        else:
            print("Lock identity changed; not removed", file=sys.stderr)


def execute(root, private, apply=False, transition=False):
    if not apply:
        return _execute_locked(root, private, apply, transition)
    from ukg02_guard import guarded
    with guarded(root, private):
        return _execute_locked(root, private, apply, transition)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--reconcile-legacy", action="store_true")
    args = parser.parse_args()
    root = args.root.resolve(strict=True)
    private = Path(os.environ.get("UKG01_PRIVATE_DIR", str(auto.private_root()))).absolute()
    try:
        return execute(root, private, args.apply, args.reconcile_legacy)
    except (RuntimeError, ValueError, OSError, subprocess.SubprocessError) as exc:
        print("BLOCKED:", str(exc) if type(exc) is RuntimeError else type(exc).__name__, file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

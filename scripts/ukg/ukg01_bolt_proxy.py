"""Dedicated bounded TLS-passthrough proxy; no graph volume or credentials."""
import hashlib
import os
from pathlib import Path
import shutil
import tempfile
from ukg01_runtime_acl import require, safe_path
import local_graph_bootstrap as graph

PROJECT = "sakhtyar-ukg01-bolt-proxy"
SERVICE = "bolt-proxy"
ACCESS = PROJECT + "_proxy_access"
PRIVATE = graph.PROJECT + "_knowledge_private"
ENTRY = ["java", "-Xmx64m", "-cp", "/opt/ukg-proxy", "BoltRelay"]
TARGET = "/opt/ukg-proxy/BoltRelay.class"
EXPECTED = {"7687/tcp": [{"HostIp": "127.0.0.1", "HostPort": "17687"}]}
OPTIONS = {"com.docker.network.bridge.host_binding_ipv4": "127.0.0.1"}


def compose(root):
    return ["compose", "-p", PROJECT, "-f", str(root / "deploy/ukg01/compose.bolt-proxy.yml")]


def class_file(r, root, env):
    javac = shutil.which("javac.exe") or shutil.which("javac")
    if not javac and os.environ.get("JAVA_HOME"):
        j = Path(os.environ["JAVA_HOME"]) / "bin" / ("javac.exe" if os.name == "nt" else "javac")
        if j.is_file():
            javac = str(j)
    require(javac, "JDK javac unavailable")
    source = safe_path(root / "scripts/ukg/BoltRelay.java")
    with tempfile.TemporaryDirectory(prefix="ukg01-relay-") as tmp:
        r.run([javac, "--release", "17", "-d", tmp, source], env, timeout=60, cwd=root)
        compiled = Path(tmp) / "BoltRelay.class"
        require(compiled.is_file() and set(p.name for p in Path(tmp).iterdir()) == {compiled.name},
                "Unexpected relay compilation artifacts")
        data = compiled.read_bytes()
        require(data.startswith(b"\xca\xfe\xba\xbe"), "Not Java bytecode")
    digest = hashlib.sha256(data).hexdigest()
    directory = root / ".local" / "ukg01-relay" / digest
    for p in (directory.parent.parent, directory.parent, directory):
        if not p.exists():
            p.mkdir(mode=0o755)
        safe_path(p)
        require(p.is_dir(), "Relay cache path is not a directory")
    path = directory / "BoltRelay.class"
    if path.exists() or path.is_symlink():
        safe_path(path)
        require(path.read_bytes() == data, "Relay cache tampered")
    else:
        with path.open("xb") as f:
            f.write(data)
        path.chmod(0o644)
    return path, digest


def ids(r, root, env):
    # Label filter avoids needing the class path to parse Compose on read-only preview.
    result = r.docker(env, "ps", "-a", "-q", "--no-trunc",
                      "--filter", "label=com.docker.compose.project=" + PROJECT,
                      "--filter", "label=com.docker.compose.service=" + SERVICE).decode().split()
    require(len(result) <= 1 and all(r.CID.fullmatch(c) for c in result), "Proxy identity ambiguous")
    return result


def validate(r, info, image, class_path=None):
    labels = info["Config"].get("Labels") or {}
    require(r.CID.fullmatch(info.get("Id", "")) and info["Image"] == image
            and labels.get("com.docker.compose.project") == PROJECT
            and labels.get("com.docker.compose.service") == SERVICE, "Wrong proxy identity")
    cfg, host = info["Config"], info["HostConfig"]
    require(cfg.get("Entrypoint") == ENTRY and not cfg.get("Cmd")
            and cfg.get("User") == "65534:65534", "Unexpected proxy command/user")
    require(host.get("ReadonlyRootfs") is True and not host.get("Privileged")
            and set(host.get("CapDrop") or []) == {"ALL"} and not host.get("CapAdd")
            and not host.get("Devices") and not host.get("PidMode")
            and not host.get("PublishAllPorts")
            and set(host.get("SecurityOpt") or []) in ({"no-new-privileges:true"}, {"no-new-privileges"}),
            "Unexpected proxy privileges")
    require(host.get("Memory") == 256 * 1024 * 1024 and host.get("PidsLimit") == 96
            and host.get("NanoCpus") == 500000000, "Unexpected proxy resource limits")
    require(host.get("PortBindings") == EXPECTED, "Unexpected proxy port binding")
    require(set(info["NetworkSettings"].get("Networks") or {}) == {ACCESS, PRIVATE},
            "Unexpected proxy networks")
    if info["State"]["Running"]:
        published = {k:v for k,v in (info["NetworkSettings"].get("Ports") or {}).items() if v}
        require(published == EXPECTED, "Proxy port not actually published")
    # Image-declared data/log volumes are explicitly replaced by bounded tmpfs.
    require(set(host.get("Tmpfs") or {}) == {"/tmp", "/data", "/logs"}, "Proxy tmpfs mismatch")
    mounts = info.get("Mounts", [])
    binds = [m for m in mounts if m.get("Type") == "bind"]
    require(len(binds) == 1 and binds[0].get("Destination") == TARGET
            and binds[0].get("RW") is False
            and all(m.get("Type") == "bind" or (m.get("Type") == "tmpfs" and m.get("Destination") in ("/tmp","/data","/logs"))
                    for m in mounts), "Unexpected proxy data mount")
    if class_path is not None:
        require(r.canonical_mount(binds[0].get("Source", "")) == r.canonical_mount(class_path),
                "Wrong bound relay class")
    return info["Id"]


def peers(r, env, graph_id, proxy_id=None):
    private = r.obj(env, "network", "inspect", PRIVATE)
    r.validate_network(env)
    expected = ({graph_id} if graph_id else set()) | ({proxy_id} if proxy_id else set())
    require(set(private.get("Containers") or {}) == expected, "Foreign/missing private network peer")
    names = r.docker(env, "network", "ls", "--filter", "name=" + ACCESS,
                     "--format", "{{.Name}}").decode().splitlines()
    if ACCESS in names:
        access = r.obj(env, "network", "inspect", ACCESS)
        labels = access.get("Labels") or {}
        require(access.get("Name") == ACCESS and access.get("Driver") == "bridge"
                and access.get("Internal") is False
                and labels.get("com.docker.compose.project") == PROJECT
                and labels.get("com.docker.compose.network") == "proxy_access"
                and (access.get("Options") or {}).get(next(iter(OPTIONS))) == next(iter(OPTIONS.values())),
                "Unapproved proxy access network")
        require(set(access.get("Containers") or {}) == ({proxy_id} if proxy_id else set()),
                "Foreign/missing proxy access network peer")
    else:
        require(proxy_id is None, "Proxy access network missing")


def ensure(r, root, env, image, graph_id):
    path, digest = class_file(r, root, env)
    env = dict(env, UKG01_RELAY_CLASS=str(path))
    existing = ids(r, root, env)
    if existing:
        info = r.obj(env, "inspect", existing[0])
        require(validate(r, info, image, path) == existing[0], "Proxy ID changed")
        peers(r, env, graph_id, existing[0] if info["State"]["Running"] else None)
    else:
        peers(r, env, graph_id)
        r.port_free()
    r.docker(env, *compose(root), "config", "--quiet")
    try:
        r.docker(env, *compose(root), "up", "-d", "--no-deps", "--no-build",
                 "--pull", "never", "--no-recreate", SERVICE, timeout=180)
        current = ids(r, root, env)
        require(len(current) == 1, "Proxy missing")
        info = r.obj(env, "inspect", current[0])
        require(validate(r, info, image, path) == current[0] and info["State"]["Running"], "Proxy not running")
        require(not existing or current == existing, "Existing proxy recreated")
        peers(r, env, graph_id, current[0])
        require(r.sha(path) == digest, "Relay bytecode changed")
        return {"id": current[0], "class_sha256": digest, "port": f"127.0.0.1:{r.PORT}"}
    except Exception:
        if not existing:
            # Stop only a new, uniquely labelled proxy of this image; never touch graph.
            try:
                current = ids(r, root, env)
                if len(current) == 1:
                    info = r.obj(env, "inspect", current[0])
                    labels = info["Config"].get("Labels") or {}
                    if info["Image"] == image and labels.get("com.docker.compose.project") == PROJECT and labels.get("com.docker.compose.service") == SERVICE:
                        r.docker(env, "stop", "--time", "10", current[0], timeout=30)
            except Exception:
                print("Proxy failure cleanup blocked; inspect proxy only")
        raise

"""Fail-closed UKG-02 provisioning guard and project-wide inter-process lock."""
from contextlib import contextmanager
import os
from pathlib import Path
import local_graph_bootstrap as graph
import ukg01_bolt_proxy as proxy
import ukg01_runtime_final as runtime
from ukg01_runtime_acl import require, safe_path, verify_private


def lock_path(private):
    """One stable lock per Docker graph project, independent of secret-file location."""
    base = Path(os.environ.get("ProgramData", str(Path.home())))
    return base / "SakhtYar" / "UKG-01" / "locks" / (graph.PROJECT + ".lock")


def check_fresh(env):
    """Refuse to create credentials when any graph/proxy resource already exists."""
    volumes = runtime.docker(env, "volume", "ls", "--format", "{{.Name}}").decode().splitlines()
    graph_containers = runtime.docker(
        env, "ps", "-a", "--filter", "label=com.docker.compose.project=" + graph.PROJECT,
        "-q").decode().split()
    proxy_containers = runtime.docker(
        env, "ps", "-a", "--filter", "label=com.docker.compose.project=" + proxy.PROJECT,
        "-q").decode().split()
    networks = runtime.docker(env, "network", "ls", "--format", "{{.Name}}").decode().splitlines()
    require(runtime.VOLUME not in volumes, "Existing graph data requires original private material")
    require(not graph_containers, "Existing graph container requires original private material")
    require(not proxy_containers, "Existing Bolt proxy requires original private material")
    require(runtime.NETWORK not in networks, "Existing graph network requires operator review")
    require(proxy.ACCESS not in networks, "Existing proxy access network requires operator review")
    runtime.port_free()


class LockBusy(RuntimeError):
    """Another process owns the project slot (or a stale lock needs review)."""


@contextmanager
def guarded(root, private):
    root = Path(root).resolve(strict=True)
    private = Path(private).absolute()
    runtime.check_root(root)
    graph.verify_local_context(os.environ)
    require(".." not in private.parts and private.resolve() == private,
            "Noncanonical private path refused")
    require(private != root and root not in private.parents,
            "Private material must remain outside repository")

    lock = lock_path(private)
    lock_root = lock.parent
    lock_root_existed = lock_root.exists()
    existing = next((p for p in (lock_root, *lock_root.parents) if p.exists()), None)
    if existing is not None:
        safe_path(existing)
    lock_root.mkdir(parents=True, exist_ok=True)
    safe_path(lock_root)
    if lock_root_existed:
        # Never silently repair a pre-existing lock directory with unknown ACLs.
        verify_private(lock_root)
    else:
        runtime.auto.secure_windows_acl(lock_root)
        verify_private(lock_root)

    # O_EXCL is atomic across processes. A stale lock intentionally fails closed.
    try:
        fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        raise LockBusy("UKG project lock is already owned") from None
    identity = os.fstat(fd)
    try:
        os.write(fd, (str(os.getpid()) + "\n").encode("ascii"))
        os.fsync(fd)
    finally:
        os.close(fd)

    try:
        runtime.auto.secure_windows_acl(lock)
        verify_private(lock)
        require(not (private / "runtime-final.lock").exists(),
                "Legacy runtime lock present; operator review required")
        if not private.exists():
            check_fresh(os.environ)
        runtime.ensure_private(root, private)
        yield
    finally:
        try:
            if lock.exists() and not lock.is_symlink() and os.path.samestat(identity, lock.stat()):
                lock.unlink()
        except FileNotFoundError:
            pass

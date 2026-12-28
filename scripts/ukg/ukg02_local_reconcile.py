"""Idempotent local UKG-02 reconciliation and bounded Neo4j recovery.

This module reuses the repository-owned UKG-01 validators and proxy. It never
recreates an existing graph container, removes a volume, or runs graph writes.
"""
from __future__ import annotations

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import local_graph_bootstrap as graph
import ukg01_runtime_final as runtime
import ukg01_bolt_proxy as proxy
from ukg01_runtime_acl import require, verify_material, verify_private


def recovery_action(info: dict) -> str:
    """Return a safe action only after runtime.validate_runtime approved identity."""
    state = (info.get("State") or {}).get("Status")
    health = ((info.get("State") or {}).get("Health") or {}).get("Status")
    if state in ("created", "exited"):
        return "start"
    if state == "paused":
        return "unpause"
    if state != "running":
        return "block"
    if health == "healthy":
        return "none"
    if health == "starting":
        return "wait"
    if health == "unhealthy":
        return "restart"
    return "block"


@contextmanager
def process_lock(path: Path):
    """Cross-process lock; lock file is intentionally retained, never stale-deleted."""
    path.parent.mkdir(parents=True, exist_ok=True)
    stream = path.open("a+b")
    try:
        runtime.auto.secure_windows_acl(path)
        if os.name == "nt":
            import msvcrt
            stream.seek(0)
            if stream.tell() == 0 and path.stat().st_size == 0:
                stream.write(b"0")
                stream.flush()
            stream.seek(0)
            try:
                msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)
            except OSError:
                raise RuntimeError("another UKG-02 reconciliation is already running") from None
            try:
                yield
            finally:
                stream.seek(0)
                msvcrt.locking(stream.fileno(), msvcrt.LK_UNLCK, 1)
        else:
            import fcntl
            try:
                fcntl.flock(stream.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            except OSError:
                raise RuntimeError("another UKG-02 reconciliation is already running") from None
            try:
                yield
            finally:
                fcntl.flock(stream.fileno(), fcntl.LOCK_UN)
    finally:
        stream.close()


def inspect_graph(env: dict, cid: str) -> dict:
    info = runtime.obj(env, "inspect", cid)
    require(info.get("Id") == cid, "Neo4j container identity changed")
    return info


def wait_healthy(env: dict, cid: str, timeout: int = 240, restart_unhealthy: bool = True) -> dict:
    deadline = time.monotonic() + timeout
    restarted = False
    while time.monotonic() < deadline:
        info = inspect_graph(env, cid)
        state = info.get("State") or {}
        if state.get("Status") != "running":
            raise RuntimeError("Neo4j stopped while waiting for health")
        health = (state.get("Health") or {}).get("Status")
        if health == "healthy":
            return info
        if health == "unhealthy":
            if restart_unhealthy and not restarted:
                runtime.docker(env, "restart", cid, timeout=120)
                restarted = True
                deadline = max(deadline, time.monotonic() + 180)
                continue
            raise RuntimeError("Neo4j remained unhealthy after one controlled restart")
        if health != "starting":
            raise RuntimeError("Neo4j healthcheck is missing or has an unknown state")
        time.sleep(5)
    raise RuntimeError("Neo4j did not become healthy before the recovery deadline")


def reconcile(root: Path, private: Path) -> dict:
    runtime.check_root(root)
    graph.verify_local_context(os.environ)
    runtime.ensure_private(root, private)
    env = runtime.build_env(root, private)

    compose = runtime.compose(root)
    runtime.docker(env, *compose, "config", "--quiet")
    image_id = graph.ensure_image(
        graph.run, env["UKG01_NEO4J_IMAGE"], env,
        root / ".local/docker-images/ukg-neo4j"
    )
    require(runtime.expected_image(env) == image_id, "Approved Neo4j image identity mismatch")

    ids = runtime.container_ids(root, env)
    actions: list[str] = []
    restarted_during_recovery = False
    if not ids:
        runtime.validate_empty_slot(env)
        # Provision from the approved Compose file, then wait for the full
        # Docker healthcheck before attempting the authenticated Bolt probe.
        runtime.docker(
            env, *compose, "up", "-d", "--no-build", "--pull", "never",
            "--no-recreate", "knowledge-graph", timeout=180
        )
        ids = runtime.container_ids(root, env)
        require(len(ids) == 1, "Neo4j container was not created uniquely")
        cid = ids[0]
        actions.append("provisioned-missing-graph-container")
    else:
        require(len(ids) == 1, "Neo4j container identity is ambiguous")
        cid = ids[0]
        # Validate image, network, mounts, TLS settings and volume BEFORE recovery.
        info = runtime.validate_runtime(root, env, image_id)
        action = recovery_action(info)
        if action == "start":
            runtime.docker(env, "start", cid, timeout=120)
            actions.append("started-existing-graph-container")
        elif action == "unpause":
            runtime.docker(env, "unpause", cid, timeout=60)
            actions.append("unpaused-existing-graph-container")
        elif action == "restart":
            runtime.docker(env, "restart", cid, timeout=120)
            restarted_during_recovery = True
            actions.append("restarted-unhealthy-graph-container")
        elif action == "wait":
            actions.append("waited-for-starting-graph-container")
        elif action == "none":
            actions.append("reused-healthy-graph-container")
        else:
            raise RuntimeError("Neo4j state is not eligible for safe automatic recovery")

    info = wait_healthy(env, cid, restart_unhealthy=not restarted_during_recovery)
    try:
        graph.authenticated_probe(cid, env)
    except ValueError as exc:
        # Never restart on an authentication mismatch; that is a credential/configuration
        # fault, not a transient service fault. Retry once for transport/readiness faults.
        if "AUTHENTICATION" in str(exc):
            raise
        runtime.docker(env, "restart", cid, timeout=120)
        actions.append("restarted-graph-after-bolt-readiness-failure")
        info = wait_healthy(env, cid, restart_unhealthy=False)
        graph.authenticated_probe(cid, env)
    require(info.get("Config", {}).get("Image") == env["UKG01_NEO4J_IMAGE"],
            "Running Neo4j image reference changed")
    info = runtime.validate_runtime(root, env, image_id)
    require(info.get("Id") == cid and info["State"]["Running"], "Neo4j identity/state changed during recovery")
    runtime.assert_exclusive_volume(env, cid)

    proxy_result = proxy.ensure(runtime, root, env, image_id, cid)
    try:
        tls_result = runtime.trusted_tls(private / "tls" / "public.crt")
    except Exception:
        # The proxy identity/configuration was validated by ensure(); restart only
        # that approved proxy once, never the graph container or its volume.
        runtime.docker(env, "restart", proxy_result["id"], timeout=120)
        actions.append("restarted-approved-bolt-proxy")
        tls_result = runtime.trusted_tls(private / "tls" / "public.crt")
    verify_material(private, root)

    # Final postconditions are checked again after proxy startup.
    final = runtime.validate_runtime(root, env, image_id)
    require(final.get("Id") == cid and final["State"]["Running"], "Neo4j changed after proxy reconciliation")
    require((final.get("State", {}).get("Health") or {}).get("Status") == "healthy",
            "Neo4j health regressed after proxy reconciliation")
    runtime.assert_exclusive_volume(env, cid)

    return {
        "schema": 1,
        "status": "READY",
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "graph_container_id": cid,
        "graph_volume": runtime.VOLUME,
        "image": env["UKG01_NEO4J_IMAGE"],
        "proxy_container_id": proxy_result["id"],
        "proxy_endpoint": proxy_result["port"],
        "tls_peer_sha256": tls_result["peer_sha256"],
        "recovery_actions": actions,
        "checks": {
            "configuration": "PASS",
            "image_digest": "PASS",
            "private_network": "PASS",
            "graph_health": "PASS",
            "authenticated_bolt": "PASS",
            "proxy_isolation": "PASS",
            "host_tls": "PASS",
            "persistent_volume": "PASS",
            "idempotency_safe_reuse": "PASS",
        },
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    args = parser.parse_args()
    root = args.root.resolve(strict=True)
    private = Path(os.environ.get("UKG01_PRIVATE_DIR", str(runtime.auto.private_root()))).absolute()
    report_path = private / "ukg02-local-runtime.json"
    try:
        # First-run only: reuse OpenSSL if present, otherwise use the existing
        # approved Windows winget path before creating private TLS material.
        if not private.exists():
            openssl = runtime.auto.ensure_openssl("openssl")
            os.environ["PATH"] = str(Path(openssl).parent) + os.pathsep + os.environ.get("PATH", "")
        # Provision the private directory before creating the lock.
        runtime.ensure_private(root, private)
        with process_lock(private / "ukg02-reconcile.lock"):
            result = reconcile(root, private)
            runtime.write_report(report_path, result)
        print("[UKG-02] CONFIGURATION=PASS")
        print("[UKG-02] PROVISIONING=READY")
        print("[UKG-02] RECOVERY=PASS")
        print("[UKG-02] JAVA_ENDPOINT=bolt+s://127.0.0.1:17687")
        print("[UKG-02] TLS=PASS")
        print("[UKG-02] VOLUME_PRESERVED=" + runtime.VOLUME)
        print("[UKG-02] SELF_HEAL=READY")
        print("REPORT=" + str(report_path))
        return 0
    except Exception as exc:
        # Do not expose subprocess output, credentials, or private file contents.
        safe = str(exc) if type(exc) is RuntimeError else type(exc).__name__
        failure = {
            "schema": 1,
            "status": "DEGRADED",
            "timestamp": datetime.now(timezone.utc).isoformat(),
            "error": safe[:240],
        }
        try:
            if private.exists():
                runtime.write_report(report_path, failure)
        except Exception:
            pass
        print("[UKG-02] SELF_HEAL=DEGRADED", file=sys.stderr)
        print("[UKG-02] REASON=" + safe[:240], file=sys.stderr)
        if private.exists():
            print("REPORT=" + str(report_path), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
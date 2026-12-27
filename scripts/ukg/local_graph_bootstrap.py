"""Local-only optional graph bootstrap. Never modifies PostgreSQL or enables graph writes."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
from graph_image_cache import ensure_image
from graph_private_material import provision_auth

PROJECT = 'sakhtyar-ukg01-knowledge'
IMAGE = re.compile(r'(?:docker\.io/library/)?neo4j:[\w.-]+@sha256:[0-9a-f]{64}\Z')


def run(args, env=None, timeout=60, stdin=None):
    return subprocess.run(args, env=env, stdin=stdin, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, timeout=timeout, check=True)


def approved_path(value, root, directory=False):
    p = Path(value)
    if not p.is_absolute() or p.is_symlink():
        raise ValueError('invalid private path')
    p = p.resolve(strict=True)
    if p == root or root in p.parents:
        raise ValueError('private material must be outside repository')
    if not (p.is_dir() if directory else p.is_file()):
        raise ValueError('invalid private material')
    return str(p)


def settings(root, env):
    image = env.get('UKG01_NEO4J_IMAGE', '')
    if not IMAGE.fullmatch(image):
        raise ValueError('approved Neo4j digest required')
    auth_value = env.get('UKG01_KNOWLEDGE_AUTH_FILE')
    if not auth_value:
        auth_value = provision_auth(env['UKG01_PRIVATE_DIR'], root)
    auth = approved_path(auth_value, root)
    tls = approved_path(env['UKG01_KNOWLEDGE_TLS_DIR'], root, True)
    for name in ('private.key', 'public.crt'):
        p = Path(tls) / name
        if p.is_symlink() or not p.is_file() or not p.stat().st_size:
            raise ValueError('TLS material missing')
    if not re.fullmatch(r'neo4j/[^\s/]{16,}', Path(auth).read_text(encoding='utf-8').strip()):
        raise ValueError('invalid auth file')
    return dict(env, UKG01_NEO4J_IMAGE=image, UKG01_KNOWLEDGE_AUTH_FILE=auth,
                UKG01_KNOWLEDGE_TLS_DIR=tls)


def verify_local_context(env):
    context = run(['docker', 'context', 'show'], env).stdout.decode().strip()
    if context not in ('desktop-linux', 'default') or env.get('DOCKER_HOST') or env.get('DOCKER_CONTEXT'):
        raise ValueError('local Docker context required')
    endpoint = json.loads(run(['docker', 'context', 'inspect', context], env).stdout)[0]['Endpoints']['docker']['Host']
    if not endpoint.startswith(('npipe://', 'unix://')):
        raise ValueError('remote Docker endpoint refused')


def has_expected_loopback_bolt_binding(info):
    """Only the approved IPv4 host-loopback Bolt mapping is permitted."""
    if not isinstance(info, dict):
        return False
    host = info.get('HostConfig')
    return isinstance(host, dict) and host.get('PortBindings') == {
        '7687/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '17687'}]
    }


def private_graph_binding(info):
    """Graph remains internal-only; tolerate the prior inert loopback request only."""
    host = info.get("HostConfig") or {}
    network = info.get("NetworkSettings") or {}
    approved = PROJECT + "_knowledge_private"
    return (host.get("NetworkMode") == approved
            and set(network.get("Networks") or {}) == {approved}
            and not host.get("PublishAllPorts")
            and "Ports" in network
            and not any((network.get("Ports") or {}).values())
            and (host.get("PortBindings") in (None, {}) or has_expected_loopback_bolt_binding(info)))



def bootstrap(root, env):
    env = settings(root, env)
    verify_local_context(env)
    image = env['UKG01_NEO4J_IMAGE']
    compose = ['docker', 'compose', '-p', PROJECT, '-f', str(root / 'deploy/ukg01/compose.knowledge.yml')]
    run(compose + ['config', '--quiet'], env)
    expected = ensure_image(run, image, env, root / '.local/docker-images/ukg-neo4j')
    # Refuse existing mismatched containers before any compose convergence.
    existing = run(compose + ['ps', '-a', '-q', 'knowledge-graph'], env).stdout.decode().split()
    for cid in existing:
        info = json.loads(run(['docker', 'inspect', cid], env).stdout)[0]
        if info['Image'] != expected or not private_graph_binding(info) or info['Config']['Labels'].get('com.docker.compose.project') != PROJECT:
            raise ValueError('existing graph container differs from approved configuration')
    run(compose + ['up', '-d', '--no-build', '--pull', 'never', '--no-recreate', 'knowledge-graph'], env, 180)
    ids = run(compose + ['ps', '-q', 'knowledge-graph'], env).stdout.decode().split()
    if len(ids) != 1:
        raise ValueError('graph container identity ambiguous')
    info = json.loads(run(['docker', 'inspect', ids[0]], env).stdout)[0]
    if info['Image'] != expected or not private_graph_binding(info) or info['Config']['Labels'].get('com.docker.compose.project') != PROJECT:
        raise ValueError('graph container differs from approved configuration')
    return authenticated_probe(ids[0], env)

def authenticated_probe(cid, env, attempts=12):
    # No credentials in host argv. TLS server policy is required by compose;
    # this probe does not establish independent CA/hostname trust.
    probe = ['docker', 'exec', cid, 'sh', '-ec',
             'auth=$(cat /run/secrets/knowledge_auth); export NEO4J_USERNAME=${auth%%/*}; export NEO4J_PASSWORD=${auth#*/}; exec cypher-shell --address bolt+ssc://localhost:7687 "RETURN 1 AS ready"']
    reason = "UNKNOWN"
    for attempt in range(attempts):
        try:
            result = run(probe, env, 10)
            if result.stdout.decode(errors="replace").split() != ["ready", "1"]:
                raise ValueError("authenticated graph probe returned unexpected result")
            return 'AUTHENTICATED_QUERY_PASS_CA_TRUST_UNVERIFIED'
        except subprocess.TimeoutExpired:
            reason = "TIMEOUT"
        except subprocess.CalledProcessError as exc:
            detail = (exc.stderr or b"").decode(errors="replace").lower()
            if "secured connection" in detail or "certificate" in detail:
                reason = "TLS_CONNECTION"
            elif "unauthorized" in detail or "authentication" in detail:
                reason = "AUTHENTICATION"
            else:
                reason = "CYPHER_SHELL_EXIT_" + str(exc.returncode)
        if attempt < attempts - 1:
            time.sleep(3)
    raise ValueError('authenticated graph probe failed: ' + reason)


def archive_check(path, container):
    if container != 'sakhtyar-local-db-1':
        raise ValueError('unexpected PostgreSQL container')
    with Path(path).open('rb') as stream:
        result = run(['docker', 'exec', '-i', container, 'pg_restore', '--list'], stdin=stream)
    if b'TOC Entries' not in result.stdout:
        raise ValueError('archive catalog missing')
    return 'ARCHIVE_CATALOG_PASS_RESTORE_UNVERIFIED'


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--root', type=Path, required=True)
    p.add_argument('--archive', type=Path)
    args = p.parse_args()
    try:
        status = archive_check(args.archive, 'sakhtyar-local-db-1') if args.archive else bootstrap(args.root.resolve(), os.environ)
        print('[UKG local] ' + status)
    except (OSError, ValueError, KeyError, subprocess.SubprocessError):
        print('[UKG local] BLOCKED: inspect approved image, private credentials, TLS and local Docker configuration')
        return 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

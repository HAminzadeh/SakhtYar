"""UKG-01 offline admission and integrity contracts. No network or database I/O."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import uuid
from datetime import datetime, timezone
from pathlib import Path

BASE = "5b2e0feeb3e1e67ef4fd15207639c5a9836688be"
ROOT = Path(__file__).resolve().parents[2]
HEX = re.compile(r"[a-f0-9]{64}\Z")
ID = re.compile(r"[a-z][a-z0-9_-]{2,63}\Z")
REF = re.compile(r"[A-Z][A-Z0-9_]{2,95}\Z")
GRAPH_IMAGE = re.compile(r"(?:docker\.io/library/)?neo4j:5\.26(?:\.\d+)?(?:-community)?@sha256:[a-f0-9]{64}\Z")
PG_IMAGE = re.compile(r"(?:docker\.io/library/)?postgres:17\.\d+-bookworm@sha256:[a-f0-9]{64}\Z")
SCOPES = frozenset({"REAL", "TEST", "KNOWLEDGE", "DEVELOPMENT"})
OPERATIONS = {
    "DOMAIN_RUNTIME": {("REAL", "postgres", "read"), ("REAL", "postgres", "write")},
    "TEST_RUNNER": {("TEST", "postgres", "read"), ("TEST", "postgres", "write"),
                    ("TEST", "neo4j", "read"), ("TEST", "neo4j", "write")},
    "GRAPH_RUNTIME": {("KNOWLEDGE", "neo4j", "read"), ("KNOWLEDGE", "neo4j", "write")},
    "DEV_WORKER": {("DEVELOPMENT", "artifact", "read"), ("DEVELOPMENT", "artifact", "write")},
    "DB_OBSERVER": {("REAL", "postgres", "inspect")},
}

class Denied(ValueError):
    """Only fixed error codes; never includes operator input or secrets."""

def require(condition, code):
    if not condition:
        raise Denied(code)

def exact_keys(obj, keys):
    require(isinstance(obj, dict) and set(obj) == set(keys), "INVALID_FIELDS")

def valid_id(value):
    return isinstance(value, str) and ID.fullmatch(value) is not None

def valid_hash(value):
    return isinstance(value, str) and HEX.fullmatch(value) is not None

def valid_ref(value):
    return isinstance(value, str) and REF.fullmatch(value) is not None

def utc_time(value):
    try:
        require(isinstance(value, str) and value.endswith("Z"), "UTC_REQUIRED")
        return datetime.fromisoformat(value[:-1] + "+00:00")
    except (ValueError, TypeError):
        raise Denied("INVALID_TIME") from None

def uuid_value(value):
    try:
        require(str(uuid.UUID(value)) == value, "INVALID_UUID")
    except (TypeError, ValueError, AttributeError):
        raise Denied("INVALID_UUID") from None

def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def validate_bindings(rows):
    require(isinstance(rows, list) and 1 <= len(rows) <= 16, "BINDING_COUNT")
    used = {k: set() for k in ("instance", "network", "credentialRef")}
    keys = set()
    for row in rows:
        exact_keys(row, ("scope", "engine", "instance", "network", "credentialRef", "database", "principal"))
        require(row["scope"] in SCOPES and row["engine"] in {"postgres", "neo4j", "artifact"}, "UNKNOWN_BINDING")
        require(all(valid_id(row[k]) for k in ("instance", "network", "database", "principal")), "INVALID_ID")
        require(valid_ref(row["credentialRef"]), "INVALID_SECRET_REFERENCE")
        key = (row["scope"], row["engine"])
        require(key not in keys, "DUPLICATE_BINDING")
        keys.add(key)
        for k, seen in used.items():
            require(row[k] not in seen, "SHARED_BOUNDARY")
            seen.add(row[k])
    return {(r["scope"], r["engine"]): r for r in rows}

def admit(rows, actor, scope, engine, operation, observed, *, enabled=False):
    """Explicit policy enablement AND trusted observed identity required.
    The caller must obtain observed identity from an attested connection/transport,
    never from an HTTP request. This function itself cannot attest network identity.
    """
    require(enabled is True, "FEATURE_DISABLED")
    require((scope, engine, operation) in OPERATIONS.get(actor, set()), "OPERATION_DENIED")
    binding = validate_bindings(rows).get((scope, engine))
    require(binding is not None, "UNKNOWN_TARGET")
    exact_keys(observed, binding.keys())
    require(observed == binding, "IDENTITY_MISMATCH")
    return True

def validate_images(graph, postgres):
    require(isinstance(graph, str) and GRAPH_IMAGE.fullmatch(graph), "GRAPH_IMAGE_NOT_PINNED")
    require(isinstance(postgres, str) and PG_IMAGE.fullmatch(postgres), "PG_IMAGE_NOT_PINNED")

def validate_artifact(data, actor_owner, now):
    exact_keys(data, ("taskId", "workerId", "artifactId", "ownerId", "correlationId",
                      "scope", "classification", "sha256", "sizeBytes", "createdAt",
                      "expiresAt", "objectKey"))
    for key in ("taskId", "workerId", "artifactId", "ownerId", "correlationId"):
        uuid_value(data[key])
    require(data["ownerId"] == actor_owner and data["scope"] == "DEVELOPMENT", "OWNER_OR_SCOPE_DENIED")
    require(data["classification"] == "SYNTHETIC_OR_ENGINEERING", "CLASSIFICATION_DENIED")
    require(valid_hash(data["sha256"]), "INVALID_HASH")
    require(type(data["sizeBytes"]) is int and 0 <= data["sizeBytes"] <= 100 * 1024**2, "SIZE_LIMIT")
    created, expires = utc_time(data["createdAt"]), utc_time(data["expiresAt"])
    require(created <= now < expires and 0 < (expires-created).total_seconds() <= 7*86400, "TTL_DENIED")
    require(data["objectKey"] == f"development/{data['ownerId']}/{data['taskId']}/{data['artifactId']}", "OBJECT_KEY_DENIED")
    return True

def verify_backup(directory, manifest, now):
    """Validate integrity only; caller authorisation, encryption and restore are separate gates."""
    exact_keys(manifest, ("version", "snapshotId", "scope", "createdAt", "expiresAt", "artifacts"))
    require(manifest["version"] == 1 and manifest["scope"] in {"TEST", "KNOWLEDGE"}, "BACKUP_SCOPE")
    uuid_value(manifest["snapshotId"])
    created, expires = utc_time(manifest["createdAt"]), utc_time(manifest["expiresAt"])
    require(created <= now < expires and (expires-created).total_seconds() <= 30*86400, "BACKUP_TTL")
    require(directory.is_dir() and not directory.is_symlink() and directory.absolute() == directory.resolve(), "INVALID_DIRECTORY")
    names = {"postgres.dump.enc", "neo4j.dump.enc"} if manifest["scope"] == "TEST" else {"neo4j.dump.enc"}
    require(isinstance(manifest["artifacts"], list) and len(manifest["artifacts"]) == len(names), "BACKUP_INCOMPLETE")
    seen = set()
    for item in manifest["artifacts"]:
        exact_keys(item, ("name", "sha256", "sizeBytes"))
        name = item["name"]
        require(name in names and name not in seen and valid_hash(item["sha256"]), "BACKUP_ENTRY")
        seen.add(name)
        p = directory / name
        require(p.is_file() and not p.is_symlink() and p.absolute() == p.resolve(), "BACKUP_PATH")
        require(type(item["sizeBytes"]) is int and p.stat().st_size == item["sizeBytes"] > 0, "BACKUP_SIZE")
        require(digest(p) == item["sha256"], "BACKUP_HASH")
    require(seen == names, "BACKUP_INCOMPLETE")
    return True

def git_blob(path):
    raw = path.read_bytes()
    # Windows checkout may be CRLF while the Git blob is LF.
    def sha(v):
        return hashlib.sha1(f"blob {len(v)}\0".encode() + v).hexdigest()
    return {sha(raw), sha(raw.replace(b"\r\n", b"\n"))}

def validate_inventory(path, root=ROOT):
    data = read_json(path)
    require(data["baseCommit"] == BASE, "BASE_MISMATCH")
    for item in data["evidence"]:
        rel = item["path"]
        require(isinstance(rel, str) and not Path(rel).is_absolute() and ".." not in Path(rel).parts
                and "\\" not in rel and ":" not in rel, "EVIDENCE_PATH")
        target = root / rel
        require(target.is_file() and target.resolve().is_relative_to(root.resolve())
                and item["gitBlobSha1"] in git_blob(target), "EVIDENCE_DRIFT")
    policy = read_json(root / "scripts/database/runtime_privileges.reviewed.json")
    require(data["privilegeObjects"] == len(policy["objects"]), "PRIVILEGE_DRIFT")
    catalog = data["catalog"]
    require(len(catalog) == len(policy["objects"]), "CATALOG_DRIFT")
    require(len({i["object"] for i in catalog}) == len(catalog), "CATALOG_DUPLICATE")
    for item in catalog:
        expected = policy["objects"].get(item["object"])
        require(expected is not None and item["decision"] == expected["decision"]
                and item["privileges"] == expected["privileges"]
                and item["consumer"] == policy["role"]
                and item["classification"] == "RESTRICTED_UNTIL_REVIEW", "CATALOG_DRIFT")
    return len(data["evidence"])

def read_json(path):
    def pairs(xs):
        result = {}
        for k, v in xs:
            require(k not in result, "DUPLICATE_JSON_KEY")
            result[k] = v
        return result
    require(path.is_file() and path.stat().st_size <= 2*1024**2, "JSON_FILE")
    return json.loads(path.read_text(encoding="utf-8-sig"), object_pairs_hook=pairs)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    inv = sub.add_parser("inventory")
    inv.add_argument("--root", type=Path, default=ROOT)
    inv.add_argument("--catalog", type=Path)
    images = sub.add_parser("images")
    images.add_argument("--graph", required=True)
    images.add_argument("--postgres", required=True)
    backup = sub.add_parser("backup-integrity")
    backup.add_argument("--directory", type=Path, required=True)
    backup.add_argument("--manifest", type=Path, required=True)
    args = parser.parse_args()
    try:
        if args.command == "inventory":
            count = validate_inventory(args.catalog or args.root/"docs/architecture/ukg-01/inventory.json", args.root)
            print(f"PASS: {count} source evidence blobs; observation only")
        elif args.command == "images":
            validate_images(args.graph, args.postgres)
            print("PASS: image reference syntax only; signature, license and CVE review pending")
        else:
            verify_backup(args.directory, read_json(args.manifest), datetime.now(timezone.utc))
            print("PASS: backup byte integrity only; encryption/auth/restore not proven")
        return 0
    except (Denied, OSError, ValueError, KeyError, TypeError) as exc:
        print(f"BLOCKED: {exc if isinstance(exc, Denied) else 'INVALID_INPUT_OR_FILE'}", file=sys.stderr)
        return 1

if __name__ == "__main__":
    sys.exit(main())

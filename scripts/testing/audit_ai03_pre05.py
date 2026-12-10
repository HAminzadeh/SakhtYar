#!/usr/bin/env python3
"""Read-only AI-03 PRE-05 source acceptance audit.

This audit reads repository files only. It never imports application code, opens a
database, calls a model/provider, contacts the network, or writes into the source
tree. Its output is evidence of static source contracts, not runtime acceptance.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path
from typing import Any

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
EXPECTED_MODULES = set("""
agent-contracts agents ai-capabilities ai-runtime analysis assembly audit automation
builder casefile config contract crawler document feasibility finance geo globalization
identity integration-neshan intelligence knowledge market-intelligence material monitoring
notification owner persian-intelligence property quality regulation risk scenario sensitivity
shared-kernel urban-planning web-bff app
""".split())
EXPECTED_BASE = "c0708cdd5e949efaaf5192c30af0edab7985d55f"
EXPECTED_AI_TESTS = 327
EXPECTED_AI_SUITES = 34
EXPECTED_ROLE_COUNT = 45
EXPECTED_CAPABILITY_COUNT = 60
EXPECTED_SCHEMA_COUNT = 40
EXPECTED_REGISTRY_SCHEMA_FILES = {
    "agent-v1.xsd",
    "capability-v1.xsd",
    "workflow-v1.xsd",
    "feasibility-preview-v1.xsd",
}
EXPECTED_E2E_COUNT = 24

SENSITIVE_PATTERNS = {
    "sdk-reference": re.compile(
        r"dev\.langchain4j|ChatLanguageModel|StreamingChatModel|EmbeddingModel|ScoringModel"
    ),
    "gateway-provider-reference": re.compile(
        r"\bAiGateway\b|\bAiModelProvider\b|\bAiModelRegistry\b|\bAiCapabilityPort\b"
    ),
    "model-invocation-shape": re.compile(
        r"\.generate\s*\(|\.chat\s*\(|\.embed(?:All)?\s*\(|\.rerank\s*\("
    ),
    "http-transport": re.compile(
        r"\bRestClient\b|\bWebClient\b|\bHttpClient\b|\bOkHttpClient\b|URLConnection"
    ),
}
ALLOWED_SOURCE_MODULES = {"agents", "ai-runtime"}
FORBIDDEN_INFRA_IMPORT = re.compile(
    r"(?m)^\s*import\s+(?:org\.springframework|dev\.langchain4j|"
    r"jakarta\.persistence|java\.net|java\.sql)\."
)


def sha256(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def git_blob(raw: bytes) -> str:
    header = f"blob {len(raw)}\0".encode("ascii")
    return hashlib.sha1(header + raw).hexdigest()


def safe_read(
    path: Path,
    root: Path,
    limit: int = 8 * 1024 * 1024,
    candidate_payload_root: Path | None = None,
) -> bytes:
    """Read source first; normalize Windows path aliases before containment checks."""
    root = root.resolve(strict=True)

    # Check the final component before resolving so even a broken symlink cannot
    # be hidden by the candidate-payload fallback.
    if path.is_symlink():
        raise ValueError(f"Expected regular non-symlink file: {path}")

    # Windows may return an 8.3 short path for TEMP while root.resolve() returns
    # its long path. Resolve the requested path first so both sides use the same
    # canonical spelling before relative_to()/containment validation.
    normalized_path = path.resolve(strict=False)
    try:
        relative = normalized_path.relative_to(root)
    except ValueError as exc:
        raise ValueError(f"Path is not rooted in repository: {path}") from exc

    selected = normalized_path
    allowed_root = root

    # A missing create-only file may be read from the staged candidate payload.
    # Existing source files always win, and source symlinks are rejected above.
    if not selected.exists() and candidate_payload_root is not None:
        if candidate_payload_root.is_symlink():
            raise ValueError("Candidate payload root must not be a symlink")
        candidate_root = candidate_payload_root.resolve(strict=True)
        if not candidate_root.is_dir():
            raise ValueError("Candidate payload root must be a regular directory")
        if (
            candidate_root == root
            or candidate_root in root.parents
            or root in candidate_root.parents
        ):
            raise ValueError("Candidate payload root must be separate from the source checkout")
        selected = candidate_root / relative
        allowed_root = candidate_root

    resolved = selected.resolve(strict=True)
    if allowed_root not in resolved.parents and resolved != allowed_root:
        raise ValueError(f"Path escaped allowed read root: {selected}")
    if selected.is_symlink() or not selected.is_file():
        raise ValueError(f"Expected regular non-symlink file: {selected}")
    if selected.stat().st_size > limit:
        raise ValueError(f"File exceeds safety limit: {relative}")
    return resolved.read_bytes()


def parse_xml(raw: bytes, label: str) -> ET.Element:
    upper = raw.upper()
    if b"<!DOCTYPE" in upper or b"<!ENTITY" in upper:
        raise ValueError(f"DTD/entity declaration forbidden in {label}")
    return ET.fromstring(raw)


def checked_in_xsd_paths(backend: Path, root: Path) -> list[str]:
    """List XSD files in module source roots only, excluding Maven build output."""
    found: list[str] = []
    for module_name in sorted(EXPECTED_MODULES - {"app"}):
        module_root = backend / "modules" / module_name
        for scope in ("main", "test"):
            source_root = module_root / "src" / scope
            if not source_root.is_dir():
                continue
            for path in sorted(source_root.rglob("*")):
                if path.is_symlink():
                    raise ValueError(f"Symlink in source inventory: {path.relative_to(root)}")
                if path.is_file() and path.suffix == ".xsd":
                    found.append(path.relative_to(root).as_posix())
    return sorted(found)


def dependency_closure(graph: dict[str, list[str]]) -> dict[str, list[str]]:
    result: dict[str, list[str]] = {}

    def visit(node: str, active: tuple[str, ...]) -> set[str]:
        if node in active:
            raise ValueError("Dependency cycle: " + " -> ".join(active + (node,)))
        if node not in graph:
            raise ValueError(f"Unknown module in dependency graph: {node}")
        found: set[str] = set()
        for child in graph[node]:
            if child not in graph:
                raise ValueError(f"Unregistered internal dependency: {node} -> {child}")
            found.add(child)
            found.update(visit(child, active + (node,)))
        return found

    for name in sorted(graph):
        result[name] = sorted(visit(name, ()))
    return result


def summarize_scenarios(plans: list[dict[str, Any]]) -> dict[str, Any]:
    expected = {f"E2E-{i:02d}" for i in range(1, EXPECTED_E2E_COUNT + 1)}
    ids = [row.get("id") for row in plans]
    if len(plans) != EXPECTED_E2E_COUNT or set(ids) != expected or len(set(ids)) != len(ids):
        raise ValueError("The E2E scenario inventory must contain E2E-01 through E2E-24 exactly once")
    by_id = {row["id"]: row for row in plans}
    counts = Counter(row.get("businessStatus") for row in plans)
    allowed = {"NOT_IMPLEMENTED_FULL_E2E", "LIMITED_CORE_FIXTURE", "FULL_BUSINESS_E2E"}
    if set(counts) - allowed:
        raise ValueError("Unknown E2E business status")
    visiting: set[str] = set()
    visited: set[str] = set()

    def walk(identifier: str) -> None:
        if identifier in visiting:
            raise ValueError(f"E2E dependency cycle at {identifier}")
        if identifier in visited:
            return
        if identifier not in by_id:
            raise ValueError(f"Unknown E2E dependency: {identifier}")
        visiting.add(identifier)
        for dependency in by_id[identifier].get("dependencies", []):
            if dependency == identifier:
                raise ValueError(f"Self dependency: {identifier}")
            walk(dependency)
        visiting.remove(identifier)
        visited.add(identifier)

    for identifier in sorted(expected):
        walk(identifier)
    return {
        "total": len(plans),
        "statusCounts": dict(sorted(counts.items())),
        "fullBusinessE2EAccepted": counts.get("FULL_BUSINESS_E2E", 0),
        "dependencyGraphAcyclic": True,
        "scope": "scenario catalog integrity only; no business scenario executed",
    }


def validate_golden_dataset(dataset: dict[str, Any]) -> dict[str, Any]:
    entries = dataset.get("cases")
    if dataset.get("version") != "1.0" or not isinstance(entries, list) or not entries:
        raise ValueError("Golden Persian dataset identity/content invalid")
    ids = [item.get("id") for item in entries]
    if any(not isinstance(x, str) or not x for x in ids) or len(set(ids)) != len(ids):
        raise ValueError("Golden Persian case IDs must be unique non-empty strings")
    if dataset.get("reviewStatus") != "PENDING_EXPERT_REVIEW":
        raise ValueError("Golden Persian dataset must remain pending expert review")
    forbidden_keys = {"nationalId", "mobile", "phone", "address", "fullName", "personName"}

    def inspect(value: Any, where: str = "root") -> None:
        if isinstance(value, float):
            raise ValueError(f"Binary float forbidden in golden data: {where}; use decimal strings")
        if isinstance(value, dict):
            for key, child in value.items():
                if key in forbidden_keys:
                    raise ValueError(f"Personal/address field forbidden in synthetic dataset: {where}.{key}")
                inspect(child, f"{where}.{key}")
        elif isinstance(value, list):
            for index, child in enumerate(value):
                inspect(child, f"{where}[{index}]")

    inspect(dataset)
    for item in entries:
        if item.get("sourceStatus") not in {
            "USER_STATED_UNVERIFIED", "SYNTHETIC_RECORD_UNVERIFIED", "UNRESOLVED"
        }:
            raise ValueError(f"Untrusted source status was promoted: {item.get('id')}")
        if not isinstance(item.get("expected"), dict):
            raise ValueError(f"Expected projection missing: {item.get('id')}")
    return {
        "version": dataset["version"],
        "cases": len(entries),
        "reviewStatus": dataset["reviewStatus"],
        "modelAccuracyClaimed": False,
        "numericRepresentation": "decimal values encoded as strings",
    }


def _registry_contracts(source: str) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    calls = re.finditer(
        r'register\(entries,\s*"([^"]+)",\s*"([^"]+)",([\s\S]*?)\);',
        source,
    )
    for match in calls:
        family, schema, body = match.groups()
        roots = re.findall(r'"([A-Za-z][A-Za-z0-9]+)"', body)
        for root in roots:
            rows.append({
                "family": family,
                "schema": schema,
                "root": root,
                "direction": "REQUEST" if root.endswith("Request") else "RESPONSE",
            })
    return rows


def validate_registry_schema_references(contracts: list[dict[str, Any]]) -> list[str]:
    """Validate registry schemaResource basenames, not repository-relative paths."""
    actual = {item.get("schema") for item in contracts}
    if any(not isinstance(name, str) or not name for name in actual):
        raise ValueError("Contract registry contains an empty or invalid schema filename")
    missing = sorted(EXPECTED_REGISTRY_SCHEMA_FILES - actual)
    unexpected = sorted(actual - EXPECTED_REGISTRY_SCHEMA_FILES)
    if missing or unexpected:
        raise ValueError(
            "Contract registry schema filename inventory differs; "
            f"missing={missing}; unexpected={unexpected}"
        )
    return sorted(actual)



def audit(
    root: str | Path,
    candidate_payload_root: str | Path | None = None,
) -> dict[str, Any]:
    root = Path(root).resolve(strict=True)
    candidate = None
    if candidate_payload_root is not None:
        candidate_input = Path(candidate_payload_root)
        if candidate_input.is_symlink():
            raise ValueError("Candidate payload root must not be a symlink")
        candidate = candidate_input.resolve(strict=True)

    def read_source(
        path: Path,
        _legacy_root: Path | None = None,
        limit: int = 8 * 1024 * 1024,
    ) -> bytes:
        return safe_read(path, root, limit, candidate)
    backend = root / "backend"
    parent_path = backend / "pom.xml"
    parent_raw = read_source(parent_path, root)
    parent = parse_xml(parent_raw, "backend/pom.xml")
    registered = [
        item.text for item in parent.findall("m:modules/m:module", NS) if item.text
    ]
    expected_paths = {
        "app" if name == "app" else f"modules/{name}"
        for name in EXPECTED_MODULES
    }
    if len(registered) != 38 or set(registered) != expected_paths:
        raise ValueError("Maven reactor must contain the reviewed 38 children (37 modules + app)")

    discovered = {
        path.parent.name
        for path in (backend / "modules").glob("*/pom.xml")
    }
    if discovered != EXPECTED_MODULES - {"app"}:
        raise ValueError("backend/modules POM directory inventory differs from the reactor")

    graph: dict[str, list[str]] = {}
    module_rows: dict[str, Any] = {}
    source_sites: list[dict[str, Any]] = []
    total_main = 0
    total_test = 0
    for name in sorted(EXPECTED_MODULES):
        base = backend / ("app" if name == "app" else f"modules/{name}")
        pom_path = base / "pom.xml"
        pom_raw = read_source(pom_path, root)
        pom = parse_xml(pom_raw, str(pom_path.relative_to(root)))
        artifact = pom.findtext("m:artifactId", namespaces=NS)
        if artifact != f"sakhtyar-{name}":
            raise ValueError(f"Unexpected Maven artifact identity for {name}: {artifact}")
        dependencies = []
        internal = []
        for dependency in pom.findall("m:dependencies/m:dependency", NS):
            group = dependency.findtext("m:groupId", namespaces=NS)
            artifact_id = dependency.findtext("m:artifactId", namespaces=NS)
            scope = dependency.findtext("m:scope", default="compile", namespaces=NS)
            dependencies.append({"group": group, "artifact": artifact_id, "scope": scope})
            if group == "com.sakhtyar":
                if not artifact_id or not artifact_id.startswith("sakhtyar-"):
                    raise ValueError(f"Invalid internal artifact in {name}")
                internal.append(artifact_id.removeprefix("sakhtyar-"))
            if group and group.startswith("dev.langchain4j") and name != "ai-runtime":
                raise ValueError(f"LangChain4j dependency outside ai-runtime: {name}")
            if name in {"agent-contracts", "ai-capabilities"} and group and (
                group.startswith("org.springframework")
                or group.startswith("dev.langchain4j")
                or group.startswith("jakarta.persistence")
            ):
                raise ValueError(f"Infrastructure/SDK dependency forbidden in {name}: {group}:{artifact_id}")
        if name != "app" and "agents" in internal:
            raise ValueError(f"Domain/module dependency on agents is forbidden: {name}")
        if name != "app" and "ai-capabilities" in internal:
            raise ValueError(f"Non-composition module depends on ai-capabilities: {name}")
        graph[name] = sorted(internal)

        files = {"mainJava": [], "testJava": [], "xsd": []}
        for scope in ("main", "test"):
            source_root = base / "src" / scope
            if not source_root.exists():
                continue
            for path in sorted(source_root.rglob("*")):
                if path.is_symlink():
                    raise ValueError(f"Symlink in source inventory: {path.relative_to(root)}")
                if not path.is_file():
                    continue
                rel = path.relative_to(root).as_posix()
                if path.suffix == ".xsd":
                    raw = read_source(path, root)
                    parse_xml(raw, rel)
                    files["xsd"].append({"path": rel, "sha256": sha256(raw)})
                elif path.suffix == ".java":
                    raw = read_source(path, root)
                    source = raw.decode("utf-8-sig", errors="strict")
                    row = {"path": rel, "sha256": sha256(raw)}
                    files["mainJava" if scope == "main" else "testJava"].append(row)
                    if scope == "main":
                        for category, pattern in SENSITIVE_PATTERNS.items():
                            if pattern.search(source):
                                source_sites.append({
                                    "module": name,
                                    "path": rel,
                                    "category": category,
                                    "scope": "lexical source candidate; not call-graph proof",
                                })
                        if name != "ai-runtime" and re.search(
                            r"(?m)^\s*import\s+dev\.langchain4j\.", source
                        ):
                            raise ValueError(f"Direct LangChain4j import outside ai-runtime: {rel}")
                        if name in {"agent-contracts", "ai-capabilities"} and FORBIDDEN_INFRA_IMPORT.search(source):
                            raise ValueError(f"Forbidden infrastructure import in {rel}")
                        if name == "ai-capabilities" and re.search(
                            r"@(Component|Service|Configuration|Bean)\b", source
                        ):
                            raise ValueError(f"Production Spring wiring is forbidden in ai-capabilities: {rel}")
        main_count = len(files["mainJava"])
        test_count = len(files["testJava"])
        total_main += main_count
        total_test += test_count
        module_rows[name] = {
            "pom": pom_path.relative_to(root).as_posix(),
            "pomSha256": sha256(pom_raw),
            "gitBlob": git_blob(pom_raw),
            "artifact": artifact,
            "dependencies": dependencies,
            "directInternal": graph[name],
            "mainJavaFiles": main_count,
            "testJavaFiles": test_count,
            "xsdFiles": len(files["xsd"]),
        }

    closures = dependency_closure(graph)
    for name, row in module_rows.items():
        row["transitiveInternal"] = closures[name]

    capability_source = read_source(
        backend / "modules/agent-contracts/src/main/java/com/sakhtyar/agentcontracts/ContractSchemas.java",
        root,
    ).decode("utf-8-sig")
    contracts = _registry_contracts(capability_source)
    if len(contracts) != EXPECTED_SCHEMA_COUNT or len({x["root"] for x in contracts}) != EXPECTED_SCHEMA_COUNT:
        raise ValueError("ContractSchemas must register exactly 40 unique roots")
    # Inventory source-controlled schema resources only. A recursive scan of
    # backend/modules also sees ignored Maven target/classes copies after a build.
    schema_paths = checked_in_xsd_paths(backend, root)
    expected_xsds = {
        "backend/modules/agent-contracts/src/main/resources/contracts/pre01/agent-v1.xsd",
        "backend/modules/agent-contracts/src/main/resources/contracts/pre01/capability-v1.xsd",
        "backend/modules/agent-contracts/src/main/resources/contracts/pre01/common-v1.xsd",
        "backend/modules/agent-contracts/src/main/resources/contracts/pre01/feasibility-preview-v1.xsd",
        "backend/modules/agent-contracts/src/main/resources/contracts/pre01/workflow-v1.xsd",
        "backend/modules/shared-kernel/src/main/resources/contracts/urban-query-v1.xsd",
    }
    if set(schema_paths) != expected_xsds:
        missing = sorted(expected_xsds - set(schema_paths))
        unexpected = sorted(set(schema_paths) - expected_xsds)
        raise ValueError(
            "Checked-in XSD inventory differs from the six reviewed resources; "
            f"missing={missing}; unexpected={unexpected}"
        )
    # ContractSchemas stores RESOURCE-relative filenames (for example
    # "agent-v1.xsd"), not repository-relative paths. Validate those basenames
    # against the four direct registry schemas, then resolve each to its exact
    # checked-in resource path. common-v1.xsd is an imported shared schema;
    # urban-query-v1.xsd belongs to shared-kernel and is not in this registry.
    registry_schema_names = validate_registry_schema_references(contracts)
    registry_resource_root = (
        "backend/modules/agent-contracts/src/main/resources/contracts/pre01"
    )
    registry_resource_paths = {
        f"{registry_resource_root}/{name}" for name in registry_schema_names
    }
    missing_registry_resources = sorted(registry_resource_paths - set(schema_paths))
    if missing_registry_resources:
        raise ValueError(
            "Contract registry references missing local XSD resources: "
            f"{missing_registry_resources}"
        )
    fixture_root = backend / "modules/agent-contracts/src/test/resources/pre01/fixtures"
    fixtures = sorted(fixture_root.glob("*.xml"))
    expected_fixtures = {item["root"] + ".xml" for item in contracts}
    if len(fixtures) != 40 or {p.name for p in fixtures} != expected_fixtures:
        raise ValueError("Expected the exact 40 synthetic XML fixtures registered by ContractSchemas")
    for fixture in fixtures:
        raw = read_source(fixture, root)
        parse_xml(raw, fixture.relative_to(root).as_posix())

    roles = json.loads(read_source(root / "docs/architecture/ai03-pre01-role-catalog.json", root))
    role_states = Counter(item.get("state") for item in roles.get("roles", []))
    if len(roles.get("roles", [])) != EXPECTED_ROLE_COUNT:
        raise ValueError("Role catalog must contain exactly 45 entries")
    if role_states.get("EXISTING_LEGACY") != 10 or role_states.get("POTENTIAL_NOT_IMPLEMENTED") != 35:
        raise ValueError("Role catalog must remain 10 existing + 35 potential")

    cap_pre02 = json.loads(read_source(root / "docs/architecture/ai03-pre02-capability-catalog.json", root))
    cap_states = Counter(item.get("state") for item in cap_pre02.get("capabilities", []))
    if len(cap_pre02.get("capabilities", [])) != EXPECTED_CAPABILITY_COUNT:
        raise ValueError("Capability catalog must contain exactly 60 entries")
    if cap_states.get("DISABLED_FIXTURE_ONLY") != 8 or cap_states.get("DISABLED_NOT_IMPLEMENTED") != 52:
        raise ValueError("Capability catalog must remain 8 fixture-only + 52 not implemented")
    if any(item.get("allowedRuntimeCallers") for item in cap_pre02["capabilities"]):
        raise ValueError("No capability has an allowed production runtime caller in PRE-05")

    scenarios = json.loads(read_source(root / "tests/e2e/scenario-plans.json", root))
    scenario_summary = summarize_scenarios(scenarios)
    migration_dir = backend / "app/src/main/resources/db/migration"
    migration_versions: dict[int, list[str]] = {}
    for path in migration_dir.glob("V*__*.sql"):
        match = re.fullmatch(r"V(\d+)__[A-Za-z0-9_]+\.sql", path.name)
        if not match:
            raise ValueError(f"Invalid migration filename: {path.name}")
        migration_versions.setdefault(int(match.group(1)), []).append(path.name)
    versions = sorted(migration_versions)
    if versions != list(range(1, 76)) or any(len(v) != 1 for v in migration_versions.values()):
        raise ValueError("Expected the current sequential V1..V75 migration inventory")

    verifier = read_source(root / "scripts/testing/verify_ai_regression_evidence.py", root).decode("utf-8")
    expected_pairs = re.findall(r"'(com\.sakhtyar\.[^']+)':\s*(\d+)", verifier)
    if len(expected_pairs) != EXPECTED_AI_SUITES:
        raise ValueError(f"Expected {EXPECTED_AI_SUITES} targeted regression suites")
    regression_minimum = sum(int(value) for _, value in expected_pairs)
    if regression_minimum != EXPECTED_AI_TESTS:
        raise ValueError("Targeted AI regression minimum must remain 327")

    dataset = json.loads(read_source(
        root / "docs/architecture/AI03-PRE05-golden-persian-dataset-v1.json", root
    ))
    dataset_summary = validate_golden_dataset(dataset)

    roadmap = read_source(root / "docs/roadmap/master-roadmap-Phase.md", root).decode("utf-8-sig")
    phase_headings = len(re.findall(r"(?m)^# Phase \d+\b", roadmap))
    roadmap_has_40 = bool(re.search(r"(?i)(40[- ]phase|phase\s*40|40\s*فاز|فاز\s*۴۰)", roadmap))
    roadmap_has_16_ai = bool(re.search(r"(?i)(16[- ]AI|AI\s*16|۱۶\s*عامل|۱۶\s*هوش)", roadmap))

    agents_dir = backend / "modules/agents/src/main/java/com/sakhtyar/agents/agent"
    agent_classes = sorted(p.stem for p in agents_dir.glob("*Agent.java") if p.is_file())
    if len(agent_classes) != 10:
        raise ValueError("Expected the ten existing Agent implementation classes")

    direct_edges = sum(len(items) for items in graph.values())
    return {
        "status": "PASS_STATIC_SOURCE_AUDIT_ONLY",
        "baseCommit": EXPECTED_BASE,
        "childModules": len(graph),
        "modulesBelowBackendModules": len(graph) - 1,
        "directInternalEdges": direct_edges,
        "cycleDetected": False,
        "parentPomGitBlob": git_blob(parent_raw),
        "modules": module_rows,
        "productionJavaFiles": total_main,
        "testJavaFiles": total_test,
        "sourceBoundaryCandidates": {
            "count": len(source_sites),
            "byCategory": dict(sorted(Counter(x["category"] for x in source_sites).items())),
            "items": source_sites,
            "limitation": "Lexical references only; not bytecode reachability, runtime interception, ACL, or network-egress proof.",
        },
        "xml": {
            "registryDefinitions": len(contracts),
            "xsdResources": schema_paths,
            "xsdCount": len(schema_paths),
            "syntheticFixtures": len(fixtures),
            "fixtureCount": len(fixtures),
            "contracts": contracts,
            "productionActivation": "existing Property XML adapter is opt-in; new capability contracts remain disabled",
        },
        "roles": {
            "total": len(roles["roles"]),
            "existingLegacy": role_states["EXISTING_LEGACY"],
            "potentialNotImplemented": role_states["POTENTIAL_NOT_IMPLEMENTED"],
        },
        "capabilities": {
            "total": len(cap_pre02["capabilities"]),
            "fixtureOnlyDisabled": cap_states["DISABLED_FIXTURE_ONLY"],
            "notImplementedDisabled": cap_states["DISABLED_NOT_IMPLEMENTED"],
            "productionRuntimeCallers": 0,
        },
        "agents": {"existingImplementations": agent_classes},
        "migrations": {
            "count": len(versions),
            "firstVersion": versions[0],
            "lastVersion": versions[-1],
            "newMigrationInThisPackage": False,
            "databaseExecutionByThisAudit": False,
        },
        "targetedRegression": {
            "suiteCount": len(expected_pairs),
            "minimumTests": regression_minimum,
            "reportVerifier": "scripts/testing/verify_ai_regression_evidence.py",
        },
        "businessE2E": scenario_summary,
        "goldenPersianDataset": dataset_summary,
        "roadmapAlignment": {
            "masterRoadmapPhaseHeadings": phase_headings,
            "fortyPhaseRoadmapFound": roadmap_has_40,
            "sixteenAiRoadmapFound": roadmap_has_16_ai,
            "status": "VERIFIED" if roadmap_has_40 and roadmap_has_16_ai else "UNVERIFIED",
            "reason": "Repository master roadmap has only its current Phase 0..8 headings; no 40-phase/16-AI source was found.",
        },
        "runtimeAcceptance": "NOT_PROVEN_BY_STATIC_AUDIT",
        "databaseAcceptance": "CI disposable Flyway smoke is separate evidence; no database was accessed by this audit.",
        "productionAcceptance": "NOT_CLAIMED",
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, required=True)
    parser.add_argument("--candidate-payload", type=Path)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    root = args.root.resolve(strict=True)
    report = args.report.resolve()
    if report == root or root in report.parents:
        raise ValueError("Report must be outside the source snapshot")
    candidate = None
    if args.candidate_payload is not None:
        if args.candidate_payload.is_symlink():
            raise ValueError("Candidate payload root must not be a symlink")
        candidate = args.candidate_payload.resolve(strict=True)
    if candidate is not None and (
        candidate == root or candidate in root.parents or root in candidate.parents
    ):
        raise ValueError("Candidate payload must be separate from the source checkout")
    result = audit(root, candidate_payload_root=candidate)
    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(
        f"[PASS] PRE-05 static audit: {result['childModules']} child modules; "
        f"{result['directInternalEdges']} direct internal edges; "
        f"{result['xml']['registryDefinitions']} XML definitions; "
        f"{result['roles']['total']} roles; {result['capabilities']['total']} capabilities; "
        f"{result['businessE2E']['total']} scenario plans. Runtime acceptance NOT claimed."
    )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:
        print(f"[BLOCKED] PRE-05 static audit: {type(exc).__name__}: {exc}", file=sys.stderr)
        raise SystemExit(2)

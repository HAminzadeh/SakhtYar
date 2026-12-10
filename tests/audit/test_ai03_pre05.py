import importlib.util
import os
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve()
CANDIDATE_ROOT = HERE.parents[2]
ROOT = pathlib.Path(
    os.environ.get("SAKHTYAR_PRE05_REPO_ROOT", str(CANDIDATE_ROOT))
).resolve()
SPEC = importlib.util.spec_from_file_location(
    "audit_ai03_pre05", CANDIDATE_ROOT / "scripts/testing/audit_ai03_pre05.py"
)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class Ai03Pre05AuditTests(unittest.TestCase):
    def test_current_repository_static_inventory(self):
        result = MODULE.audit(ROOT, candidate_payload_root=CANDIDATE_ROOT)
        self.assertEqual("PASS_STATIC_SOURCE_AUDIT_ONLY", result["status"])
        self.assertEqual(38, result["childModules"])
        self.assertEqual(128, result["directInternalEdges"])
        self.assertEqual(40, result["xml"]["registryDefinitions"])
        self.assertEqual(6, result["xml"]["xsdCount"])
        self.assertEqual(40, result["xml"]["fixtureCount"])
        self.assertEqual(45, result["roles"]["total"])
        self.assertEqual(60, result["capabilities"]["total"])
        self.assertEqual(24, result["businessE2E"]["total"])
        self.assertEqual(327, result["targetedRegression"]["minimumTests"])

    def test_candidate_payload_supplies_missing_create_only_file(self):
        with tempfile.TemporaryDirectory() as temporary:
            base = pathlib.Path(temporary)
            source = base / "source"
            candidate = base / "candidate"
            source.mkdir()
            candidate.mkdir()
            staged = candidate / "docs/architecture/new.json"
            staged.parent.mkdir(parents=True)
            staged.write_text('{"candidate":true}', encoding="utf-8")
            self.assertEqual(
                b'{"candidate":true}',
                MODULE.safe_read(
                    source / "docs/architecture/new.json",
                    source,
                    candidate_payload_root=candidate,
                ),
            )

    def test_candidate_payload_never_overrides_existing_source_file(self):
        with tempfile.TemporaryDirectory() as temporary:
            base = pathlib.Path(temporary)
            source = base / "source"
            candidate = base / "candidate"
            source.mkdir()
            candidate.mkdir()
            source_file = source / "docs/architecture/item.json"
            candidate_file = candidate / "docs/architecture/item.json"
            source_file.parent.mkdir(parents=True)
            candidate_file.parent.mkdir(parents=True)
            source_file.write_text('{"source":true}', encoding="utf-8")
            candidate_file.write_text('{"candidate":true}', encoding="utf-8")
            self.assertEqual(
                b'{"source":true}',
                MODULE.safe_read(
                    source_file, source, candidate_payload_root=candidate
                ),
            )

    def test_xsd_inventory_ignores_maven_target_copies(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary)
            backend = root / "backend"
            source_xsd = (
                backend / "modules/agent-contracts/src/main/resources/contracts/pre01/agent-v1.xsd"
            )
            test_xsd = (
                backend / "modules/agent-contracts/src/test/resources/contracts/test-only.xsd"
            )
            target_copy = (
                backend / "modules/agent-contracts/target/classes/contracts/pre01/agent-v1.xsd"
            )
            for path in (source_xsd, test_xsd, target_copy):
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("<schema/>", encoding="utf-8")
            self.assertEqual(
                [
                    "backend/modules/agent-contracts/src/main/resources/contracts/pre01/agent-v1.xsd",
                    "backend/modules/agent-contracts/src/test/resources/contracts/test-only.xsd",
                ],
                MODULE.checked_in_xsd_paths(backend, root),
            )

    def test_contract_registry_accepts_resource_filenames(self):
        rows = [
            {"schema": name}
            for name in sorted(MODULE.EXPECTED_REGISTRY_SCHEMA_FILES)
        ]
        self.assertEqual(
            sorted(MODULE.EXPECTED_REGISTRY_SCHEMA_FILES),
            MODULE.validate_registry_schema_references(rows),
        )

    def test_contract_registry_rejects_repository_paths_and_unknown_names(self):
        rows = [
            {"schema": "backend/modules/agent-contracts/src/main/resources/contracts/pre01/agent-v1.xsd"},
            {"schema": "capability-v1.xsd"},
            {"schema": "workflow-v1.xsd"},
            {"schema": "feasibility-preview-v1.xsd"},
        ]
        with self.assertRaisesRegex(ValueError, "schema filename inventory"):
            MODULE.validate_registry_schema_references(rows)

    def test_declared_dependency_cycle_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "Dependency cycle"):
            MODULE.dependency_closure({"a": ["b"], "b": ["a"]})

    def test_dependency_closure_is_transitive_and_sorted(self):
        result = MODULE.dependency_closure({
            "a": ["b", "c"], "b": ["d"], "c": ["d"], "d": []
        })
        self.assertEqual(["b", "c", "d"], result["a"])

    def test_e2e_catalog_is_inventory_not_business_acceptance(self):
        plans = [
            {"id": f"E2E-{i:02d}", "businessStatus":
             ("LIMITED_CORE_FIXTURE" if i == 14 else "NOT_IMPLEMENTED_FULL_E2E"),
             "dependencies": []}
            for i in range(1, 25)
        ]
        result = MODULE.summarize_scenarios(plans)
        self.assertEqual(24, result["total"])
        self.assertEqual(0, result["fullBusinessE2EAccepted"])
        self.assertEqual(23, result["statusCounts"]["NOT_IMPLEMENTED_FULL_E2E"])

    def test_golden_dataset_rejects_binary_float(self):
        dataset = {
            "version": "1.0",
            "reviewStatus": "PENDING_EXPERT_REVIEW",
            "cases": [{
                "id": "SYN-01",
                "sourceStatus": "USER_STATED_UNVERIFIED",
                "expected": {"landAreaM2": 250.5},
            }],
        }
        with self.assertRaisesRegex(ValueError, "Binary float"):
            MODULE.validate_golden_dataset(dataset)

    def test_golden_dataset_rejects_personal_fields(self):
        dataset = {
            "version": "1.0",
            "reviewStatus": "PENDING_EXPERT_REVIEW",
            "cases": [{
                "id": "SYN-01",
                "sourceStatus": "USER_STATED_UNVERIFIED",
                "expected": {"address": "synthetic"},
            }],
        }
        with self.assertRaisesRegex(ValueError, "Personal/address"):
            MODULE.validate_golden_dataset(dataset)

    def test_golden_dataset_keeps_unverified_source_status(self):
        dataset = {
            "version": "1.0",
            "reviewStatus": "PENDING_EXPERT_REVIEW",
            "cases": [{
                "id": "SYN-01",
                "sourceStatus": "USER_STATED_UNVERIFIED",
                "expected": {"landAreaM2": "250.50"},
            }],
        }
        result = MODULE.validate_golden_dataset(dataset)
        self.assertFalse(result["modelAccuracyClaimed"])
        self.assertEqual("PENDING_EXPERT_REVIEW", result["reviewStatus"])


if __name__ == "__main__":
    unittest.main()

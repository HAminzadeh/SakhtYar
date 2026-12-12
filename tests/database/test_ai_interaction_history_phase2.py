import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MIGRATION = ROOT / "backend/app/src/main/resources/db/migration/V77__ai_interaction_history.sql"
POLICY = ROOT / "scripts/database/migration_runtime_policy.json"

class AiInteractionHistoryPhase2Test(unittest.TestCase):
    def test_migration_creates_exactly_six_history_tables(self):
        sql = MIGRATION.read_text(encoding="utf-8")
        expected = {
            "ai_interaction_trace", "ai_interaction_event", "ai_interaction_model_attempt",
            "ai_interaction_agent_handoff", "ai_interaction_tool_call", "ai_interaction_feedback"
        }
        found = set()
        for line in sql.splitlines():
            line = line.strip()
            if line.upper().startswith("CREATE TABLE "):
                found.add(line.split()[2].lower())
        self.assertEqual(expected, found)
        self.assertIn("execution_id UUID NOT NULL", sql)
        recorder = (ROOT / "backend/modules/ai-interaction-history/src/main/java/com/sakhtyar/aiinteractionhistory/AiInteractionHistoryRecorder.java").read_text(encoding="utf-8")
        self.assertIn("on conflict (trace_id, event_key) do nothing", recorder.lower())

    def test_migration_does_not_grant_runtime_privileges(self):
        sql = MIGRATION.read_text(encoding="utf-8").lower()
        self.assertNotIn("grant ", sql)
        self.assertNotIn("alter role", sql)

    def test_runtime_policy_declares_reviewable_minimum_not_delete_or_update(self):
        if not POLICY.exists():
            self.skipTest("Run from the repository after the guarded patch has been applied.")
        policy = json.loads(POLICY.read_text(encoding="utf-8"))
        tables = policy["77"]["tables"]
        self.assertEqual(6, len(tables))
        for rule in tables.values():
            self.assertEqual(["SELECT", "INSERT"], rule["privileges"])
            self.assertEqual(["UPDATE", "DELETE", "TRUNCATE"], rule["forbidden"])

    def test_recorder_is_opt_in_until_migration_and_runtime_grants_are_ready(self):
        recorder = (ROOT / "backend/modules/ai-interaction-history/src/main/java/com/sakhtyar/aiinteractionhistory/AiInteractionHistoryRecorder.java").read_text(encoding="utf-8")
        self.assertIn('havingValue = "true", matchIfMissing = false', recorder)

if __name__ == "__main__":
    unittest.main()

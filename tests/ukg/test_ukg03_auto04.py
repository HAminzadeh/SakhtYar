"""Offline wiring/contract checks, not a replacement for Spring/browser fixtures."""
import unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
class Auto04Contract(unittest.TestCase):
    def test_api_security_order(self):
        path=ROOT/'backend/modules/identity/src/main/java/com/sakhtyar/identity/config/SecurityConfig.java'
        text=path.read_text(encoding='utf-8')
        self.assertLess(text.index('"/api/v1/admin/operations/engineering/**").denyAll()'),text.index('"/api/v1/admin/operations/**"'))
        self.assertIn('"/api/v1/admin/operations/engineering/retry").hasAuthority("USER_MANAGE")',text)
    def test_dashboard_contract(self):
        panel=(ROOT/'frontend/src/pages/EngineeringGraphPanel.tsx').read_text(encoding='utf-8')
        operations=(ROOT/'frontend/src/pages/OperationsPage.tsx').read_text(encoding='utf-8')
        for s in ('query.isPending','query.isError','!snapshot','hasPermission(\'USER_MANAGE\')','refetchInterval: 30000','publicationAllowed: false'):
            self.assertIn(s,panel)
        self.assertIn('<EngineeringGraphPanel/>',operations)
    def test_draft_only(self):
        root=ROOT/'backend/app/src/main/java/com/sakhtyar/ukg/auto'
        for name in ('EngineeringController','EngineeringAgentTools','EngineeringRequestGuard'):
            text=(root/(name+'.java')).read_text(encoding='utf-8')
            self.assertIn('@Profile("(local | development | dev) & !production & !prod & !server & !test")',text)
        self.assertNotIn('DataSource',(root/'EngineeringController.java').read_text(encoding='utf-8'))

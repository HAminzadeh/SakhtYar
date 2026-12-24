import sys, unittest, subprocess
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/"scripts/ukg"))
import local_graph_bootstrap as graph
import ukg01_acceptance as acceptance
class SharedRuntimeTests(unittest.TestCase):
    def test_probe(self):
        with patch.object(graph,"run",return_value=subprocess.CompletedProcess([],0,b"ready\n1\n",b"")) as run:
            self.assertIn("PASS",graph.authenticated_probe("cid",{},1))
            self.assertIn("bolt+ssc://",run.call_args.args[0][-1])
    def test_wrong_result(self):
        with patch.object(graph,"run",return_value=subprocess.CompletedProcess([],0,b"wrong",b"")):
            with self.assertRaises(ValueError): graph.authenticated_probe("cid",{},1)
    def test_zero_tests(self):
        with patch.object(acceptance,"run",return_value=subprocess.CompletedProcess([],0,"","Ran 0 tests")):
            self.assertEqual(acceptance.check_tests(Path(".") )["status"],"BLOCKED")

import sys, unittest, subprocess, json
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
    def test_acceptance_checks_exact_loopback_binding(self):
        good = {'7687/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '17687'}]}
        for bindings, expected in ((good, 'PASS'), ({}, 'PASS'),
                ({'7687/tcp': [{'HostIp': '0.0.0.0', 'HostPort': '17687'}]}, 'BLOCKED')):
            net = graph.PROJECT + "_knowledge_private"
            info = {'Image': 'approved-id', 'HostConfig': {'PortBindings': bindings, 'NetworkMode': net},
                    'NetworkSettings': {'Networks': {net: {}}, 'Ports': {}},
                    'Config': {'Labels': {'com.docker.compose.project': graph.PROJECT}}}
            replies = [subprocess.CompletedProcess([], 0, s, '') for s in
                       ('cid', json.dumps([{'Id': 'approved-id'}]), json.dumps([info]))]
            with self.subTest(bindings=bindings), \
                 patch.object(graph, 'verify_local_context'), \
                 patch.object(acceptance, 'run', side_effect=replies), \
                 patch.object(graph, 'authenticated_probe') as probe:
                self.assertEqual(acceptance.check_connectivity({'UKG01_NEO4J_IMAGE': 'approved'})['status'], expected)
                self.assertEqual(probe.called, expected == 'PASS')

    def test_zero_tests(self):
        with patch.object(acceptance,"run",return_value=subprocess.CompletedProcess([],0,"","Ran 0 tests")):
            self.assertEqual(acceptance.check_tests(Path(".") )["status"],"BLOCKED")

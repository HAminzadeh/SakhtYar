"""Sanitized count-only evidence from fresh Maven Surefire XML reports.
Run after clean test/verify; never publish raw Surefire XML or logs.
"""
import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET

EXPECTED = {'com.sakhtyar.airuntime.external.ExternalChatContractTest': 49, 'com.sakhtyar.airuntime.ollama.OllamaLoopbackContractTest': 16, 'com.sakhtyar.airuntime.transport.PinnedTransportContractTest': 6, 'com.sakhtyar.agents.agent.PersianAgentExtractionTest': 2, 'com.sakhtyar.agents.provider.Ai01GatewayAdmissionTest': 12, 'com.sakhtyar.agents.provider.Ai02GatewayPolicyTest': 20, 'com.sakhtyar.agents.provider.Ai02RoutingPolicyTest': 21, 'com.sakhtyar.agents.provider.AiExecutionAdmissionTest': 8, 'com.sakhtyar.agents.provider.ollama.OllamaRuntimeBridgeTest': 12, 'com.sakhtyar.agents.security.AgentDataAdmissionTest': 7, 'com.sakhtyar.agents.conversation.AgentConversationAdmissionTest': 6, 'com.sakhtyar.agents.provider.ollama.LegacyLocalAdmissionTest': 5, 'com.sakhtyar.agents.provider.AiBudgetAdmissionTest': 4, 'com.sakhtyar.agents.provider.AiConfigurationDriftTest': 6, 'com.sakhtyar.agents.provider.AiRecoveryProbeTest': 3, 'com.sakhtyar.agents.provider.AiPriceRevisionTest': 12, 'com.sakhtyar.agents.provider.AiRouteRevisionTest': 7, 'com.sakhtyar.agents.provider.AiFallbackBackoffTest': 7, 'com.sakhtyar.agents.agent.PersianAgentFailureBoundaryTest': 3, 'com.sakhtyar.agentcontracts.ContractFoundationTest': 13, 'com.sakhtyar.aicapabilities.DisabledCapabilityPortTest': 2, 'com.sakhtyar.agentcontracts.ContractCodecTest': 8, 'com.sakhtyar.agentcontracts.PersianFactPolicyTest': 8, 'com.sakhtyar.aicapabilities.CapabilityFixtureTest': 14, 'com.sakhtyar.agents.core.AgentExecutionScopeTest': 18, 'com.sakhtyar.agents.core.AgentWorkflowBoundaryTest': 8, 'com.sakhtyar.agents.core.PropertyXmlExchangeTest': 8, 'com.sakhtyar.agents.core.AgentSecurityBoundaryTest': 5, 'com.sakhtyar.agents.api.AgentControllerAdmissionTest': 2, 'com.sakhtyar.agents.core.AgentObservabilityTest': 14, 'com.sakhtyar.agents.provider.GatewayObservabilityTest': 6, 'com.sakhtyar.agents.api.ContractInspectorTest': 7, 'com.sakhtyar.agents.core.AgentRestCompatibilityTest': 5, 'com.sakhtyar.agents.api.AgentChatTraceTest': 3}

EXPECTED.update({'com.sakhtyar.airuntime.api.Ai12RuntimeSafetyTest': 1, 'com.sakhtyar.agents.provider.Ai12InvocationPermitTest': 1, 'com.sakhtyar.agents.control.Ai12ReceiptTest': 1, 'com.sakhtyar.agents.control.Ai11GovernanceControllerTest': 10, 'com.sakhtyar.agents.provider.ollama.OllamaRuntimeBridgeTest': 13})

def check(backend: Path):
    result=[]
    for name, minimum in EXPECTED.items():
        module=("ai-runtime" if name.startswith("com.sakhtyar.airuntime.") else
                "agent-contracts" if name.startswith("com.sakhtyar.agentcontracts.") else
                "ai-capabilities" if name.startswith("com.sakhtyar.aicapabilities.") else "agents")
        path=backend / "modules" / module / "target" / "surefire-reports" / ("TEST-"+name+".xml")
        raw=path.read_bytes()
        if len(raw)>16*1024*1024 or b"<!DOCTYPE" in raw or b"<!ENTITY" in raw:
            raise ValueError(f"Unsafe report: {name}")
        suite=ET.fromstring(raw)
        if suite.tag!="testsuite" or suite.attrib.get("name")!=name:
            raise ValueError(f"Report identity mismatch: {name}")
        row={key:int(suite.attrib[key]) for key in ("tests","failures","errors","skipped")}
        if row["tests"]<minimum or any(row[key]!=0 for key in ("failures","errors","skipped")):
            raise ValueError(f"Regression gate failed: {name} {row}")
        if len(suite.findall("testcase")) != row["tests"]:
            raise ValueError(f"Testcase count mismatch: {name}")
        result.append({"suite":name,"minimum":minimum,**row})
    return {"scope":"targeted AI regression, not operational acceptance","total":sum(x["tests"] for x in result),"suites":result}

def main():
    p=argparse.ArgumentParser();p.add_argument("--backend",type=Path,required=True);p.add_argument("--report",type=Path,required=True)
    args=p.parse_args();result=check(args.backend)
    args.report.parent.mkdir(parents=True,exist_ok=True)
    args.report.write_text(json.dumps(result,indent=2)+"\n",encoding="utf-8")
    print(f"[PASS] Verified {result['total']} targeted AI tests; no failures/errors/skips.")
if __name__=="__main__": main()

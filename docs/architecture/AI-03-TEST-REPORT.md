# AI-03 Test Report

## Hosted preparation status

- Base SHA verified against GitHub `v2`: `b36f5bc43499ddcaa4187d3d4b3753111db6a88d`
- Source paths and patch preimages: recorded in `manifest.json`
- Patch replacement counts: statically checked against exact GitHub source content
- ZIP structure and payload postimage hashes: PASS
- ZIP SHA-256 sidecar: PASS
- Java compilation: NOT RUN in this hosted environment
- Maven/JUnit execution: NOT RUN in this hosted environment
- Windows PowerShell 5.1 execution: NOT RUN in this hosted environment

## Verify mode test scope

The PowerShell `Verify` mode runs the agents-module reactor compile, then all 35 existing agents-module test classes plus the three new AI-03 test classes:

- Agent request merge, Persian extraction and failure-boundary regression
- Agent execution scope, security boundary, workflow boundary, observability, REST compatibility and XML exchange
- AI-01/AI-02 gateway admission, policy, routing, budget, configuration drift, execution admission, fallback, price, prompt registry, recovery, route revision and gateway observability
- Fake provider and Ollama local admission/runtime/tester boundaries
- API/controller/contract inspector, conversation admission, Persian input canonicalization/normalization, knowledge jurisdiction, learning candidate, data admission and numeric helper tests
- New typed Agent contract catalog, Persian AiServices/gateway adapter and Persian AI parameter policy tests

The script streams Maven output and reports elapsed time and exit codes. A PASS result must be based on the user's actual Verify output, not this package preparation report.

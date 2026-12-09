package com.sakhtyar.agentcontracts;

import org.junit.jupiter.api.Test;

class ContractFoundationTest {
    @Test void registryAndFixtures() throws Exception { ContractFoundationChecks.registryAndFixtures(); }
    @Test void unknownIdentity() throws Exception { ContractFoundationChecks.unknownIdentity(); }
    @Test void malformedAndExtraFields() throws Exception { ContractFoundationChecks.malformedAndExtraFields(); }
    @Test void externalResources() throws Exception { ContractFoundationChecks.externalResources(); }
    @Test void sizeAndEncoding() throws Exception { ContractFoundationChecks.sizeAndEncoding(); }
    @Test void scopeAndHeader() throws Exception { ContractFoundationChecks.scopeAndHeader(); }
    @Test void numericAndCurrency() throws Exception { ContractFoundationChecks.numericAndCurrency(); }
    @Test void evidenceTrust() throws Exception { ContractFoundationChecks.evidenceTrust(); }
    @Test void statusAndClarification() throws Exception { ContractFoundationChecks.statusAndClarification(); }
    @Test void workflowDag() throws Exception { ContractFoundationChecks.workflowDag(); }
    @Test void capabilityDiscriminator() throws Exception { ContractFoundationChecks.capabilityDiscriminator(); }
    @Test void extensionBoundary() throws Exception { ContractFoundationChecks.extensionBoundary(); }
    @Test void immutablePort() throws Exception { ContractFoundationChecks.immutablePort(); }
}

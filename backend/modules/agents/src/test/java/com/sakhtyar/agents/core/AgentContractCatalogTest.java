
package com.sakhtyar.agents.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentContractCatalogTest {

    @Test
    void rejectsDuplicateAgentRegistration() {

        SakhtyarAgent first = mock(SakhtyarAgent.class);
        SakhtyarAgent second = mock(SakhtyarAgent.class);

        when(first.type()).thenReturn(AgentType.PERSIAN);
        when(second.type()).thenReturn(AgentType.PERSIAN);

        when(first.version()).thenReturn("1.0");
        when(second.version()).thenReturn("1.0");

        assertThatThrownBy(() ->
            new AgentRegistry(List.of(first, second))
        )
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Duplicate agent registration");
    }

    @Test
    void exposesVersionedContractsForExactlyTheTenRegisteredAgents() {

        List<SakhtyarAgent> agents =
            Arrays.stream(AgentType.values())
                .map(type -> {

                    SakhtyarAgent agent =
                        mock(SakhtyarAgent.class);

                    when(agent.type()).thenReturn(type);
                    when(agent.displayName()).thenReturn(type.name());
                    when(agent.version()).thenReturn("1.0");

                    return agent;
                })
                .toList();

        AgentRegistry registry = new AgentRegistry(agents);

        List<AgentContractDescriptor> contracts =
            AgentContractCatalog.descriptors(registry);

        assertThat(contracts).hasSize(10);

        assertThat(contracts)
            .extracting(AgentContractDescriptor::agentType)
            .containsExactlyInAnyOrder(AgentType.values());

        AgentContractDescriptor persian =
            contracts.stream()
                .filter(item ->
                    item.agentType() == AgentType.PERSIAN
                )
                .findFirst()
                .orElseThrow();

        assertThat(persian.modelPolicy())
            .contains("POLICY_AWARE_GATEWAY_ONLY");

        assertThat(persian.executionMode())
            .isEqualTo("HYBRID");

        assertThat(persian.payloadMode())
            .contains("TYPED_PERSIAN_EXTRACTION");

        assertThat(persian.confidencePolicy())
            .contains("UN_CALIBRATED");

        assertThat(persian.statusPolicy())
            .contains("NEEDS_INPUT");

        assertThat(persian.errorPolicy())
            .contains("SCHEMA_FAILURES_ARE_NOT_FALLBACK");

        assertThat(persian.xmlTransportEnabled()).isFalse();

        // All other Agents must remain deterministic.
        // Validate both the execution policy and its no-LLM restriction.
        assertThat(
            contracts.stream()
                .filter(item ->
                    item.agentType() != AgentType.PERSIAN
                )
                .allMatch(item ->
                    item.modelPolicy().startsWith(
                        "DETERMINISTIC_JAVA_ONLY"
                    )
                        && item.modelPolicy().contains(
                        "NO_LLM_CALCULATION_OR_VERDICT"
                    )
                )
        ).isTrue();
    }
}

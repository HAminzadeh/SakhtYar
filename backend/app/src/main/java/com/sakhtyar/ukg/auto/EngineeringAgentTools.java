package com.sakhtyar.ukg.auto;

import com.sakhtyar.agents.core.AgentTool;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Dedicated engineering tool registry, deliberately not offered to domain/legal agents or model providers.
 */
@Component
@Profile("(local | development | dev) & !production & !prod & !server & !test")
public final class EngineeringAgentTools implements AgentTool<EngineeringAgentTools.Input, EngineeringAgentTools.Context> {
    public record Input(String scope, String snapshot, String changedFactId, int depth, int limit) {
    }

    public record Context(String tool, String knowledgeClass, EngineeringReadModel.Impact impact,
                          boolean mutationAllowed, boolean publicationAllowed, boolean localPublicationAllowed) {
    }

    private final AutoSyncLifecycle lifecycle;
    private final EngineeringRequestGuard guard;

    public EngineeringAgentTools(AutoSyncLifecycle lifecycle, EngineeringRequestGuard guard) {
        this.lifecycle = lifecycle;
        this.guard = guard;
    }

    @Override
    public String name() {
        return "engineering.developer.context.v1";
    }

    public List<String> capabilities() {
        return List.of(name());
    }

    @Override
    public Context execute(Input input) {
        return guard.run(EngineeringAccess.Capability.DEVELOPER_CONTEXT, input == null ? "" : input.scope(), "AGENT_CONTEXT", () -> {
            if (input == null) throw new EngineeringReadModel.Fault("INVALID_INPUT");
            var impact = lifecycle.readModel().impact(input.snapshot(), input.changedFactId(), input.depth(), input.limit());
            boolean approved = !impact.stale() && lifecycle.approved(impact.version());
            return new Context(name(), approved ? "ENGINEERING_APPROVED_LOCAL" : "ENGINEERING_DRAFT",
                    impact, false, false, approved);
        });
    }
}

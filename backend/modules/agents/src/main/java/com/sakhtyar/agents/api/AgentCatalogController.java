package com.sakhtyar.agents.api;

import com.sakhtyar.agents.core.AgentContractCatalog;
import com.sakhtyar.agents.core.AgentContractDescriptor;
import com.sakhtyar.agents.core.AgentRegistry;
import java.util.List;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Additive read-only endpoint for versioned contracts of registered Agents.
 */
@RestController
@RequestMapping("/api/v1/agents/registry")
public class AgentCatalogController {

    private final AgentRegistry registry;

    public AgentCatalogController(AgentRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @GetMapping("/contracts")
    public List<AgentContractDescriptor> contracts() {
        return AgentContractCatalog.descriptors(registry);
    }
}

package com.sakhtyar.airuntime.mcp;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Converts ONLY the reviewed local descriptor. Does not register a ToolExecutor or call a model. */
public final class McpToolSpecificationAdapter {
    private McpToolSpecificationAdapter(){}
    public static ToolSpecification reviewed(Descriptor descriptor){
        if(!McpContract.descriptor().equals(descriptor))throw fail(Code.SCHEMA_DRIFT);
        // Never translate arbitrary remote JSON Schema, descriptions, metadata, or instructions.
        return ToolSpecification.builder().name(TOOL).description(McpContract.descriptor().description())
                .parameters(JsonObjectSchema.builder().additionalProperties(false).build()).build();
    }
}

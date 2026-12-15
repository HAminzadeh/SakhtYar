package com.sakhtyar.airuntime.mcp;

import java.net.URI;
import java.time.*;
import java.util.Objects;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Explicit acceptance-harness entry point, not an auto-configured product connector. */
public final class McpLocalFixtureFactory {
    private McpLocalFixtureFactory(){}
    public static McpClient open(McpAdmission.Guard guard,ConnectorBudget sharedBudget,URI approved,URI target,String syntheticToken,Duration timeout,McpClient.Audit audit){
        Objects.requireNonNull(guard);var binding=guard.current();
        McpAdmission.require(binding,binding,Instant.now(),true);
        var wire=new LocalMcpJsonWire(approved,target,syntheticToken,timeout);
        try{return new McpClient(guard,sharedBudget,Clock.systemUTC(),System::nanoTime,wire,audit);}
        catch(RuntimeException e){wire.close();throw e;}
    }
}

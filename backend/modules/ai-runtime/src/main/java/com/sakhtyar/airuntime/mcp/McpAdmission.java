package com.sakhtyar.airuntime.mcp;

import java.net.URI;
import java.time.Instant;
import java.util.*;
import static com.sakhtyar.airuntime.mcp.McpContract.*;

/** Server-owned admission. No real outbound MCP route is enabled by this release. */
public final class McpAdmission {
    private McpAdmission(){}
    public enum Scope { TEST, LOCAL_FIXTURE, REAL }
    public enum Workspace { PRODUCT, ENGINEERING }
    public record Binding(String actor, UUID caseId, Scope scope, Workspace workspace, Instant expiresAt) {
        public Binding { if(actor==null||actor.isBlank()||actor.length()>150||caseId==null||scope==null||workspace==null||expiresAt==null)throw fail(Code.DENIED); }
        @Override public String toString(){return "McpBinding[redacted]";}
    }
    @FunctionalInterface public interface Guard { Binding current(); }
    public static void require(Binding expected,Binding actual,Instant now,boolean network){
        if(Thread.currentThread().isInterrupted())throw fail(Code.CANCELLED);
        if(com.sakhtyar.airuntime.api.RuntimeSafety.stopped())throw fail(Code.DISABLED);
        if(expected==null||actual==null||!expected.equals(actual)||now==null||!now.isBefore(expected.expiresAt())||expected.workspace()!=Workspace.PRODUCT)throw fail(Code.DENIED);
        if(expected.scope()==Scope.REAL)throw fail(Code.DISABLED);
        if(network && expected.scope()!=Scope.LOCAL_FIXTURE)throw fail(Code.DENIED);
    }
    /** Exact numeric loopback fixture endpoint: no DNS, arbitrary URL, path, proxy or redirect. */
    public static URI fixtureEndpoint(URI configured,URI requested){
        if(configured==null||!configured.equals(requested)||!"http".equals(configured.getScheme())||!"127.0.0.1".equals(configured.getHost())||configured.getPort()<1024||configured.getPort()>65535||!"/mcp".equals(configured.getRawPath())||configured.getRawUserInfo()!=null||configured.getRawQuery()!=null||configured.getRawFragment()!=null)throw fail(Code.DENIED);
        return configured;
    }
    /** Validate future HTTPS candidate configuration only; NOT permission to connect. */
    public static void requireApprovedHttps(URI configured,Set<URI> approved){
        if(configured==null||approved==null||!approved.contains(configured)||!"https".equals(configured.getScheme())||configured.getHost()==null||!configured.getHost().matches("[a-z][a-z0-9.-]*\\.[a-z][a-z0-9-]*")||configured.getHost().endsWith(".local")||configured.getHost().endsWith(".localhost")||configured.getHost().endsWith(".internal")||configured.getRawUserInfo()!=null||configured.getRawQuery()!=null||configured.getRawFragment()!=null||!"/mcp".equals(configured.getRawPath())||(configured.getPort()!=-1&&configured.getPort()!=443))throw fail(Code.DENIED);
        // DNS/IP pinning and central per-request egress authorization are mandatory before any real adapter exists.
        throw fail(Code.DISABLED);
    }
}

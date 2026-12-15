package com.sakhtyar.airuntime.mcp;

import java.util.*;

/** Reviewed, deliberately closed JSON-RPC subset; no remote descriptions enter a model catalogue. */
public final class McpContract {
    private McpContract() {}
    public static final String VERSION = "2025-11-25";
    public static final String TOOL = "connector-status";
    public static final int MAX_BYTES = 16384;
    public static final Map<String,Object> INPUT_SCHEMA = Map.of("type", "object", "properties", Map.of(), "additionalProperties", false);
    public static final Map<String,Object> OUTPUT_SCHEMA = Map.of("type", "object", "properties", Map.of("status", Map.of("type", "string", "enum", List.of("LOCAL_ONLY", "UNAVAILABLE"))), "required", List.of("status"), "additionalProperties", false);
    public enum Code { DENIED, DISABLED, UNKNOWN_TOOL, INVALID_ARGUMENTS, SCHEMA_DRIFT, INVALID_RESPONSE, VERSION_MISMATCH, AUTHENTICATION, RATE_LIMIT, CIRCUIT_OPEN, TIMEOUT, CANCELLED, TRANSPORT, OUTPUT_LIMIT, AUDIT_FAILURE }
    public static final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(Objects.requireNonNull(code).name()); this.code=code; }
        public Code code(){return code;}
    }
    public enum Status { LOCAL_ONLY, UNAVAILABLE }
    public record Descriptor(String name, String description, Map<String,Object> inputSchema, Map<String,Object> outputSchema, boolean readOnly) {}
    public static Descriptor descriptor(){return new Descriptor(TOOL,"Read local connector availability only; no case data.",INPUT_SCHEMA,OUTPUT_SCHEMA,true);}
    public static Map<String,Object> toolDefinition(){return Map.of("name",TOOL,"description",descriptor().description(),"inputSchema",INPUT_SCHEMA,"outputSchema",OUTPUT_SCHEMA,"annotations",Map.of("readOnlyHint",true,"destructiveHint",false,"idempotentHint",true,"openWorldHint",false));}
    public static Failure fail(Code code){return new Failure(code);}
    public static Map<?,?> object(Object value){if(!(value instanceof Map<?,?> map))throw fail(Code.INVALID_RESPONSE);return map;}
    public static void exact(Map<?,?> map, String... names){if(!map.keySet().equals(Set.of(names)))throw fail(Code.INVALID_RESPONSE);}
    public static Map<String,Object> request(int id,String method,Map<String,Object> params){return Map.of("jsonrpc","2.0","id",id,"method",method,"params",params);}
    public static Map<String,Object> notification(){return Map.of("jsonrpc","2.0","method","notifications/initialized");}
    public static Map<String,Object> initialize(int id){return request(id,"initialize",Map.of("protocolVersion",VERSION,"capabilities",Map.of(),"clientInfo",Map.of("name","sakhtyar-local-mcp","version","1.0")));}
    public static Map<?,?> result(Map<?,?> response,int id){
        exact(response,"jsonrpc","id","result");
        if(!"2.0".equals(response.get("jsonrpc"))||!Integer.valueOf(id).equals(response.get("id")))throw fail(Code.INVALID_RESPONSE);
        return object(response.get("result"));
    }
    public static void validateInitialize(Map<?,?> r){
        exact(r,"protocolVersion","capabilities","serverInfo");
        if(!VERSION.equals(r.get("protocolVersion")))throw fail(Code.VERSION_MISMATCH);
        Map<?,?> caps=object(r.get("capabilities"));exact(caps,"tools");
        if(!Map.of("listChanged",false).equals(caps.get("tools")))throw fail(Code.SCHEMA_DRIFT);
        Map<?,?> server=object(r.get("serverInfo"));exact(server,"name","version");
        if(!"sakhtyar-local-mcp".equals(server.get("name"))||!"1.0".equals(server.get("version")))throw fail(Code.SCHEMA_DRIFT);
    }
    public static void validateDiscovery(Map<?,?> r){
        exact(r,"tools");
        if(!(r.get("tools") instanceof List<?> list)||list.size()!=1||!toolDefinition().equals(list.getFirst()))throw fail(Code.SCHEMA_DRIFT);
    }
    public static Status validateCall(Map<?,?> r){
        exact(r,"content","structuredContent","isError");
        // Text, URLs, resource links, attachments and instructions are never consumed.
        if(!Boolean.FALSE.equals(r.get("isError"))||!List.of().equals(r.get("content")))throw fail(Code.INVALID_RESPONSE);
        Map<?,?> data=object(r.get("structuredContent"));exact(data,"status");
        Object value=data.get("status");
        if(!(value instanceof String text))throw fail(Code.INVALID_RESPONSE);
        try{return Status.valueOf(text);}catch(IllegalArgumentException ex){throw fail(Code.INVALID_RESPONSE);}
    }
    public static void requireTool(String name,Map<?,?> args){if(!TOOL.equals(name))throw fail(Code.UNKNOWN_TOOL);if(args==null||!args.isEmpty())throw fail(Code.INVALID_ARGUMENTS);}
}

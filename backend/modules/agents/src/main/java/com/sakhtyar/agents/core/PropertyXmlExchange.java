package com.sakhtyar.agents.core;

import com.sakhtyar.agentcontracts.ContractSchemas;
import com.sakhtyar.agentcontracts.ContractXmlCodec;
import com.sakhtyar.agentcontracts.ContractXmlCodec.Element;
import com.sakhtyar.agentcontracts.ContractXmlCodec.Part;
import com.sakhtyar.agentcontracts.ContractXmlCodec.Text;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import javax.xml.namespace.QName;

/** Internal, opt-in property projection. No REST route/production caller is registered.
 * Unmapped legacy fields/statuses fail closed; message/confidence/timestamp remain in the legacy result sidecar.
 * This is not a complete lossless AgentResult serializer. Only existing schema fields are accepted.
 */
final class PropertyXmlExchange {
    private static final String NS=ContractSchemas.BASE+"agent/v1", COMMON=ContractSchemas.COMMON;
    private static final List<String> FIELDS=List.of("landAreaM2","frontageM","passageWidthM","buildingAreaM2",
            "constructionYear","existingFloors","existingUnits","orientation","propertyType","buildingCondition",
            "province","city","district","neighborhood","address","location","latitude","longitude",
            "registryMainNo","registrySubNo","registrySection","postalCode","parkingSpaces","basementFloors",
            "hasElevator","hasParking","hasBasement","isCorner","isVacantLand","cornerPosition","zoneCode","landUse");
    private static final Set<String> DECIMAL=Set.of("landAreaM2","frontageM","passageWidthM","buildingAreaM2","latitude","longitude");
    private static final Set<String> COUNT=Set.of("constructionYear","existingFloors","existingUnits","parkingSpaces","basementFloors");
    private static final Set<String> BOOL=Set.of("hasElevator","hasParking","hasBasement","isCorner","isVacantLand");
    private PropertyXmlExchange(){}
    record Result(AgentResult legacy,byte[] xml){
        Result{Objects.requireNonNull(legacy);xml=xml.clone();}
        @Override public byte[] xml(){return xml.clone();}
    }
    private static ContractSchemas.DeclaredHeader header(AgentRequest r,UUID correlation){
        return new ContractSchemas.DeclaredHeader(r.requestId(),Objects.requireNonNull(correlation),r.caseId(),r.conversationId(),"REAL","fa-IR","AGENT_BUS",null,null,null);
    }
    private static Element leaf(String ns,String name,String value){return new Element(new QName(ns,name),Map.of(),List.of(new Text(value)));}
    private static Element branch(String ns,String name,List<? extends Part> values){return new Element(new QName(ns,name),Map.of(),new ArrayList<Part>(values));}
    private static Element headerNode(ContractSchemas.DeclaredHeader h){
        var v=new ArrayList<Part>();v.add(leaf(COMMON,"requestId",h.requestId().toString()));v.add(leaf(COMMON,"correlationId",h.correlationId().toString()));
        if(h.caseId()!=null)v.add(leaf(COMMON,"caseId",h.caseId().toString()));
        v.add(leaf(COMMON,"conversationId",h.conversationId().toString()));v.add(leaf(COMMON,"scope",h.scope()));v.add(leaf(COMMON,"locale",h.locale()));v.add(leaf(COMMON,"caller",h.caller()));
        return branch(NS,"header",v);
    }
    private static BigDecimal number(Object v){
        if(v instanceof BigDecimal d)return d;
        if(v instanceof BigInteger||v instanceof Byte||v instanceof Short||v instanceof Integer||v instanceof Long)return new BigDecimal(v.toString());
        throw invalid();
    }
    private static String text(String key,Object value){
        if(DECIMAL.contains(key)||COUNT.contains(key)){
            BigDecimal n=number(value);
            if(n.precision()>30||Math.abs((long)n.scale())>30)throw invalid();
            if(COUNT.contains(key))return n.toBigIntegerExact().toString();
            return n.toPlainString();
        }
        if(BOOL.contains(key)){if(!(value instanceof Boolean b))throw invalid();return b.toString();}
        if(!(value instanceof String s)||s.isEmpty())throw invalid();return s;
    }
    private static List<Part> fields(Map<String,Object> map,boolean response,UUID expectedCase){
        var out=new ArrayList<Part>();
        for(String k:map.keySet())if(!FIELDS.contains(k)&&!(response&&Set.of("propertyId","caseId").contains(k)))throw invalid();
        if(response&&map.containsKey("caseId")){
            Object c=map.get("caseId");if(c instanceof String s)c=UUID.fromString(s);
            if(!Objects.equals(c,expectedCase))throw new SecurityException("AGENT_XML_CASE_MISMATCH");
        }
        if(response&&map.containsKey("propertyId")){
            Object p=map.get("propertyId");UUID id=p instanceof UUID u?u:UUID.fromString((String)p);out.add(leaf(NS,"propertyId",id.toString()));
        }
        for(String k:FIELDS)if(map.containsKey(k))out.add(leaf(NS,k,text(k,map.get(k))));
        return out;
    }
    private static byte[] encode(ContractSchemas.Key key,ContractSchemas.DeclaredHeader h,List<Part> nodes){
        var root=new Element(key.root(),Map.of(new QName("version"),key.version()),nodes);
        return ContractXmlCodec.encode(new ContractXmlCodec.Message(key,h,root));
    }
    static byte[] request(AgentRequest trusted,UUID correlation){
        trusted=AgentInputSnapshot.copy(trusted);if(!trusted.message().isEmpty())throw invalid();
        var h=header(trusted,correlation);return encode(AgentXmlDescriptors.require(AgentType.PROPERTY).input(),h,
                List.of(headerNode(h),leaf(NS,"intent","PROPERTY_ANALYSIS"),branch(NS,"payload",fields(trusted.parameters(),false,trusted.caseId()))));
    }
    static void validateRequest(byte[] xml,AgentRequest trusted,UUID correlation){
        var key=AgentXmlDescriptors.require(AgentType.PROPERTY).input();
        var expected=ContractXmlCodec.decode(request(trusted,correlation),key);
        var actual=ContractXmlCodec.decode(xml,key);
        if(!actual.header().equals(expected.header()))throw new SecurityException("AGENT_XML_HEADER_MISMATCH");
        // Compare validated structure including all input fields. Formatting whitespace inside complex elements
        // is not accepted by this strict internal exchange; callers use the deterministic encoder.
        if(!actual.root().equals(expected.root()))throw invalid();
    }
    static Result response(AgentRequest trusted,UUID correlation,AgentResult result){
        if(result.agent()!=AgentType.PROPERTY||result.status()!=AgentStatus.SUCCESS||!result.warnings().isEmpty()||!result.missingFields().isEmpty())throw invalid();
        var h=header(trusted,correlation);var payload=fields(result.data(),true,trusted.caseId());
        if(payload.isEmpty())throw invalid();
        var key=AgentXmlDescriptors.require(AgentType.PROPERTY).output();
        byte[] xml=encode(key,h,List.of(headerNode(h),leaf(NS,"status",result.status().name()),branch(NS,"payload",payload)));
        if(!ContractXmlCodec.decode(xml,key).header().equals(h))throw invalid();
        return new Result(result,xml);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("PROPERTY_XML_PROJECTION_UNSUPPORTED");}
}

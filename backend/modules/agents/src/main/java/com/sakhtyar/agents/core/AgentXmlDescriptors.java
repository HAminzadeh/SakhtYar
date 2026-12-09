package com.sakhtyar.agents.core;

import com.sakhtyar.agentcontracts.ContractSchemas;
import java.util.*;
import javax.xml.namespace.QName;

/** Reviewed XML identities; the descriptor is not a runtime enablement or authorization flag. */
public final class AgentXmlDescriptors {
    private static final String NS=ContractSchemas.BASE+"agent/v1";
    private static final Map<AgentType,Pair> ALL=build();
    public record Pair(ContractSchemas.Key input,ContractSchemas.Key output){}
    private AgentXmlDescriptors(){}
    private static Map<AgentType,Pair> build(){
        var result=new EnumMap<AgentType,Pair>(AgentType.class);
        for(AgentType type:AgentType.values()){
            String n=type.name().charAt(0)+type.name().substring(1).toLowerCase(Locale.ROOT);
            var in=new ContractSchemas.Key(new QName(NS,n+"Request"),ContractSchemas.VERSION,ContractSchemas.Direction.REQUEST);
            var out=new ContractSchemas.Key(new QName(NS,n+"Response"),ContractSchemas.VERSION,ContractSchemas.Direction.RESPONSE);
            ContractSchemas.require(in);ContractSchemas.require(out);
            result.put(type,new Pair(in,out));
        }
        ContractSchemas.compileAll();return Map.copyOf(result);
    }
    public static Pair require(AgentType type){return Objects.requireNonNull(ALL.get(type),"AGENT_XML_DESCRIPTOR_UNKNOWN");}
    public static Map<String,Object> metadata(ContractSchemas.Key key,String legacyType){
        return Map.of("schemaVersion",AgentContracts.SCHEMA_VERSION,"type",legacyType,
                "xmlNamespace",key.root().getNamespaceURI(),"xmlRoot",key.root().getLocalPart(),
                "xmlVersion",key.version(),"xmlActive",false);
    }
}

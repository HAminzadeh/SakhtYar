package com.sakhtyar.aicapabilities;
import com.sakhtyar.agentcontracts.*;
import java.util.*;
import javax.xml.namespace.QName;
import static com.sakhtyar.agentcontracts.AiCapabilityPort.Code;
/** Metadata only. All production capabilities are disabled; no authorization or model call. */
public final class CapabilityRegistry {
    public enum Mode { DETERMINISTIC_ONLY, RULE_FIRST, AI_ASSISTED, AI_REQUIRED }
    public record Descriptor(Code code,String version,ContractSchemas.Key input,ContractSchemas.Key output,String owner,Set<Mode> supportedModes,int maxBytes,int maxAttempts,boolean productionEnabled){
        public Descriptor{Objects.requireNonNull(code);Objects.requireNonNull(version);Objects.requireNonNull(input);Objects.requireNonNull(output);Objects.requireNonNull(owner);supportedModes=Set.copyOf(supportedModes);if(productionEnabled||maxBytes<1||maxBytes>ContractSchemas.MAX_BYTES||maxAttempts!=1||!version.equals(ContractSchemas.VERSION)||input.direction()!=ContractSchemas.Direction.REQUEST||output.direction()!=ContractSchemas.Direction.RESPONSE)throw new IllegalArgumentException("CAPABILITY_DESCRIPTOR_INVALID");ContractSchemas.require(input);ContractSchemas.require(output);}
    }
    private static final Map<Code,Descriptor> MAP=build();
    private static Map<Code,Descriptor> build(){var m=new EnumMap<Code,Descriptor>(Code.class);for(Code c:Code.values()){
        String root=switch(c){case INTENT_DETECTION->"IntentDetection";case ENTITY_EXTRACTION->"PersianExtraction";case TEXT_SUMMARIZATION->"TextSummarization";case TEXT_CLASSIFICATION->"TextClassification";case TEXT_EXPLANATION->"FinancialExplanation";case QUESTION_GENERATION->"QuestionGeneration";case RESPONSE_GENERATION->"ResponseGeneration";case INCONSISTENCY_DETECTION->"InconsistencyDetection";};
        var d=new Descriptor(c,ContractSchemas.VERSION,key(root+"Request",ContractSchemas.Direction.REQUEST),key(root+"Response",ContractSchemas.Direction.RESPONSE),"ai-capabilities",Set.of(Mode.DETERMINISTIC_ONLY),ContractSchemas.MAX_BYTES,1,false);
        if(m.putIfAbsent(c,d)!=null)throw new IllegalStateException("CAPABILITY_DUPLICATE");}ContractSchemas.compileAll();return Map.copyOf(m);}
    private static ContractSchemas.Key key(String root,ContractSchemas.Direction d){return new ContractSchemas.Key(new QName(ContractSchemas.BASE+"capability/v1",root),ContractSchemas.VERSION,d);}
    public static Descriptor require(Code code,String version){var d=MAP.get(Objects.requireNonNull(code));if(d==null||!d.version().equals(version))throw new IllegalArgumentException("CAPABILITY_UNKNOWN");return d;}
    public static Map<Code,Descriptor> descriptors(){return MAP;}
}

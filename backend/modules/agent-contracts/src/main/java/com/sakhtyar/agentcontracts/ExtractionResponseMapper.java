package com.sakhtyar.agentcontracts;
import java.time.Instant;
import java.util.*;
import javax.xml.namespace.QName;
import static com.sakhtyar.agentcontracts.PersianFactPolicy.*;
import static com.sakhtyar.agentcontracts.ContractXmlCodec.*;

/** Inactive JSON proposal -> checked facts -> canonical XML adapter. No provider, data access,
 * or permission grant. Binding and evidence stamps must originate from a future authorized adapter. */
public final class ExtractionResponseMapper {
    private ExtractionResponseMapper(){}
    private static final String NS=ContractSchemas.BASE+"capability/v1",C=ContractSchemas.COMMON;
    private static final ContractSchemas.Key IN=new ContractSchemas.Key(new QName(NS,"PersianExtractionRequest"),"1.0",ContractSchemas.Direction.REQUEST), OUT=new ContractSchemas.Key(new QName(NS,"PersianExtractionResponse"),"1.0",ContractSchemas.Direction.RESPONSE);
    public record EvidenceStamp(UUID id,String sourceVersion,Instant observedAt){public EvidenceStamp{Objects.requireNonNull(id);Objects.requireNonNull(sourceVersion);Objects.requireNonNull(observedAt);if(!sourceVersion.matches("[A-Za-z0-9_.:-]{1,128}"))throw invalid();}}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("EXTRACTION_MAPPING_INVALID");}
    private static Element leaf(String ns,String name,String value){return new Element(new QName(ns,name),Map.of(),List.of(new Text(value)));}
    private static Element node(String ns,String name,List<Part> parts){return new Element(new QName(ns,name),Map.of(),parts);}
    private static String field(Field f){return switch(f){case LAND_AREA_M2->"landAreaM2";case FRONTAGE_M->"frontageM";case EXISTING_FLOORS->"existingFloors";};}
    public static AiCapabilityPort.Result map(byte[] request,AiCapabilityPort.ExecutionBinding binding,Instant now,List<Fact> sources,Set<Field> required,String proposal,Map<Field,EvidenceStamp> stamps){
        Objects.requireNonNull(now);Objects.requireNonNull(binding);if(!now.isBefore(binding.validUntil())||Thread.currentThread().isInterrupted())throw invalid();
        var input=decode(request,IN);if(!input.header().equals(binding.expectedHeader()))throw invalid();
        if(sources==null||sources.size()>61||sources.stream().anyMatch(x->x.source()==Source.MODEL_PROPOSAL))throw invalid();
        var facts=new ArrayList<>(sources);facts.addAll(parseNumericProposal(proposal));var resolution=resolve(facts,required);
        var parts=new ArrayList<Part>();parts.add(input.root().child("header"));
        boolean complete=resolution.complete()&&!resolution.accepted().isEmpty();
        parts.add(leaf(NS,"status",complete?"SUCCESS":"NEEDS_INPUT"));
        if(complete){
            var payload=new ArrayList<Part>();var evidence=new ArrayList<Part>();var used=new HashSet<UUID>();
            for(Field f:Field.values())if(resolution.accepted().containsKey(f)){
                Fact fact=resolution.accepted().get(f);EvidenceStamp stamp=Objects.requireNonNull(stamps.get(f));
                if(stamp.observedAt().isAfter(now)||!used.add(stamp.id())||!fact.reference().matches("[A-Za-z0-9_.:/#-]{1,256}"))throw invalid();
                String value=f==Field.EXISTING_FLOORS?fact.value().toBigIntegerExact().toString():fact.value().toPlainString();payload.add(leaf(NS,field(f),value));
                evidence.add(node(NS,"evidence",List.of(leaf(C,"id",stamp.id().toString()),leaf(C,"sourceType",fact.source().name()),leaf(C,"sourceRef",fact.reference()),leaf(C,"sourceVersion",stamp.sourceVersion()),leaf(C,"observedAt",stamp.observedAt().toString()),leaf(C,"verification","UNVERIFIED"),leaf(C,"extractor","SERVER_PROJECTION"),leaf(C,"fieldPath",field(f)))));
            }
            parts.add(node(NS,"payload",payload));parts.addAll(evidence);
        }else{
            var problem=EnumSet.noneOf(Field.class);problem.addAll(resolution.conflicts());problem.addAll(resolution.missing());if(problem.isEmpty())problem.add(Field.LAND_AREA_M2);
            for(Field f:problem){String code=resolution.conflicts().contains(f)?"CONFLICTING_VALUE":"MISSING_VALUE";parts.add(node(NS,"issue",List.of(leaf(C,"code",code),leaf(C,"messageKey",code),leaf(C,"fieldPath",field(f)),leaf(C,"severity","WARNING"),leaf(C,"retryable","false"))));}
        }
        var root=new Element(OUT.root(),Map.of(new QName("version"),"1.0",new QName("code"),"ENTITY_EXTRACTION"),parts);
        byte[] response=encode(new Message(OUT,input.header(),root));
        return new AiCapabilityPort.Result(complete?AiCapabilityPort.Status.SUCCESS:AiCapabilityPort.Status.NEEDS_INPUT,complete?"EXTRACTION_PROJECTED":"EXTRACTION_NEEDS_INPUT",response);
    }
}

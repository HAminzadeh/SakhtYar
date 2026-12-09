package com.sakhtyar.agentcontracts;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.xml.namespace.QName;
import static com.sakhtyar.agentcontracts.ContractSchemas.*;

/** Standalone JDK 21 checks also invoked by JUnit; no mocks, network, DB or provider. */
public final class ContractFoundationChecks {
    private static void check(boolean value){if(!value)throw new AssertionError("Contract assertion failed");}
    private static Key key(String name){return descriptors().keySet().stream().filter(k->k.root().getLocalPart().equals(name)).findFirst().orElseThrow();}
    private static String fixture(String name) throws Exception {
        try(InputStream in=ContractFoundationChecks.class.getResourceAsStream("/pre01/fixtures/"+name+".xml")){
            if(in==null)throw new AssertionError("Missing fixture: "+name);
            return new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    private static ValidatedEnvelope valid(String name,String xml){return validate(xml.getBytes(StandardCharsets.UTF_8),key(name));}
    private static void deny(Runnable action){try{action.run();}catch(IllegalArgumentException ex){return;}throw new AssertionError("Expected rejection");}
    private static void bad(String name,String xml){deny(()->valid(name,xml));}
    public static void registryAndFixtures() throws Exception {
        compileAll();check(descriptors().size()==40);
        for(Key k:descriptors().keySet()) {
            String n=k.root().getLocalPart(), xml=fixture(n);check(valid(n,xml).key().equals(k));
            // Every root has its own negative example: unregistered version.
            bad(n,xml.replace("version=\"1.0\">","version=\"2.0\">").replace("version=\"1.0\" code=","version=\"2.0\" code="));
        }
        try{descriptors().clear();throw new AssertionError("Mutable registry");}catch(UnsupportedOperationException expected){}
    }
    public static void unknownIdentity() throws Exception {
        String s=fixture("PropertyRequest");
        bad("PropertyRequest",s.replace("/agent/v1","/agent/v2"));
        bad("PropertyRequest",s.replace("PropertyRequest","FinancialRequest"));
        deny(()->require(new Key(new QName(BASE+"agent/v1","UnknownRequest"),"1.0",Direction.REQUEST)));
        deny(()->require(new Key(key("PropertyRequest").root(),"1.1",Direction.REQUEST)));
        deny(()->require(new Key(key("PropertyRequest").root(),"1.0",Direction.RESPONSE)));
    }
    public static void malformedAndExtraFields() throws Exception {
        String s=fixture("PropertyRequest");
        bad("PropertyRequest",s.replace("</payload>","<arbitraryMap>unsafe</arbitraryMap></payload>"));
        bad("PropertyRequest",s.replace("</payload>",""));
        bad("PropertyRequest",s.replace("<intent>PROPERTY_ANALYSIS</intent>","<intent>UNKNOWN</intent>"));
        bad("PropertyRequest",s.replace("<c:requestId>","<c:requestIdExtra>"));
    }
    public static void externalResources() throws Exception {
        String s=fixture("PersianRequest");
        String dtd="<!DOCTYPE PersianRequest [<!ENTITY probe SYSTEM 'file:///nonexistent-pre01-fixture'>]>";
        bad("PersianRequest",s.replace("?>","?>"+dtd).replace("داده مصنوعی","&probe;"));
        bad("PersianRequest",s.replace("?>","?><!DOCTYPE PersianRequest>"));
        bad("PersianRequest",s.replace("</payload>","<xi:include xmlns:xi='http://www.w3.org/2001/XInclude' href='file:///nonexistent-pre01-fixture'/></payload>"));
        bad("PersianRequest",s.replace("<PersianRequest ","<PersianRequest xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:schemaLocation='urn:test file:///nonexistent-pre01.xsd' "));
    }
    public static void sizeAndEncoding() throws Exception {
        String s=fixture("PersianRequest");
        deny(()->validate(new byte[MAX_BYTES+1],key("PersianRequest")));
        deny(()->validate(new byte[]{(byte)0xC3,0x28},key("PersianRequest")));
        bad("PersianRequest","\uFEFF"+s);
        bad("PersianRequest",s.replace("UTF-8","UTF-16"));
        bad("PersianRequest",s.replace("<?xml version=\"1.0\"","<?xml version=\"1.1\""));
        bad("PersianRequest",s.replace("</payload>","<x>".repeat(40)+"</x>".repeat(40)+"</payload>"));
        bad("PersianRequest",s.replace("داده مصنوعی","x".repeat(8193)));
    }
    public static void scopeAndHeader() throws Exception {
        String s=fixture("PropertyRequest"); var v=valid("PropertyRequest",s);
        requireDeclaredMatch(v,v.header());
        var forged=valid("PropertyRequest",s.replace("<c:caller>FIXTURE</c:caller>","<c:caller>ADMIN</c:caller>"));
        deny(()->requireDeclaredMatch(forged,v.header()));
        bad("PropertyRequest",s.replaceAll("<c:runId>[^<]+</c:runId>",""));
        bad("PropertyRequest",s.replace("<c:scope>TEST</c:scope>","<c:scope>REAL</c:scope>"));
        String f=fixture("FinancialRequest");bad("FinancialRequest",f.replaceAll("<c:caseId>[^<]+</c:caseId>",""));
        deny(ContractSchemas::requireApprovalAuthority);
    }
    public static void numericAndCurrency() throws Exception {
        String p=fixture("PropertyRequest");
        valid("PropertyRequest",p.replaceFirst("500\\.125","500.1234567890"));
        bad("PropertyRequest",p.replaceFirst("500\\.125","-1"));
        bad("PropertyRequest",p.replaceFirst("500\\.125","1.12345678901"));
        String f=fixture("FinancialResponse");
        bad("FinancialResponse",f.replace("currency=\"IRR\"","currency=\"UNKNOWN\""));
        bad("FinancialResponse",f.replace(" currency=\"IRR\"",""));
        valid("FinancialResponse",f.replace("currency=\"IRR\"","currency=\"TOMAN\""));
        check(explicitTomanToIrr(new BigDecimal("0.1234567890")).equals(new BigDecimal("1.2345678900")));
        String m=fixture("MunicipalityResponse");bad("MunicipalityResponse",m.replace("<coverageRatio>0.6</coverageRatio>","<coverageRatio>1.01</coverageRatio>"));
    }
    public static void evidenceTrust() throws Exception {
        String p=fixture("PropertyRequest");
        bad("PropertyRequest",p.replace("<c:verification>UNVERIFIED</c:verification>","<c:verification>VERIFIED</c:verification>"));
        bad("PropertyRequest",p.replace("<c:sourceVersion>1</c:sourceVersion>",""));
        bad("PropertyRequest",p.replace("<c:confidence>0.8</c:confidence>","<c:confidence>2</c:confidence>"));
        bad("PropertyRequest",p.replace("<c:verification>","<c:validFrom>2026-02-01T00:00:00Z</c:validFrom><c:validUntil>2026-01-01T00:00:00Z</c:validUntil><c:verification>"));
        String ev=p.substring(p.indexOf("<evidence>"),p.indexOf("</evidence>")+11);bad("PropertyRequest",p.replace(ev,ev+ev));
    }
    public static void statusAndClarification() throws Exception {
        String s=fixture("PropertyResponse");
        bad("PropertyResponse",s.replaceAll("<payload>.*?</payload>",""));
        bad("PropertyResponse",s.replace("<status>SUCCESS</status>","<status>FAILED</status>"));
        bad("PropertyResponse",s.replace("<status>SUCCESS</status>","<status>NEEDS_INPUT</status>"));
        String err=s.replaceAll("<payload>.*?</payload>","").replaceAll("<evidence>.*?</evidence>","").replace("<status>SUCCESS</status>","<status>FAILED</status>");
        err=err.replace("</PropertyResponse>","<issue><c:code>INVALID_INPUT</c:code><c:messageKey>INVALID_INPUT</c:messageKey><c:severity>ERROR</c:severity><c:retryable>false</c:retryable></issue></PropertyResponse>");
        valid("PropertyResponse",err);
        String clarification=err.replace("<status>FAILED</status>","<status>NEEDS_INPUT</status>").replace("</PropertyResponse>","<clarification><c:field>landAreaM2</c:field><c:reason>AMBIGUOUS</c:reason><c:questionKey>ASK_AREA</c:questionKey><c:requestRef>00000000-0000-4000-8000-000000000001</c:requestRef><c:revision>1</c:revision></clarification></PropertyResponse>");
        valid("PropertyResponse",clarification);
    }
    public static void workflowDag() throws Exception {
        String w=fixture("WorkflowRequest");
        String id="00000000-0000-4000-8000-000000000004";
        String second="00000000-0000-4000-8000-000000000005";
        bad("WorkflowRequest",w.replace("</step>","<dependsOn>"+id+"</dependsOn></step>"));
        bad("WorkflowRequest",w.replace("</step>","<dependsOn>"+second+"</dependsOn></step>"));
        bad("WorkflowRequest",w.replace("<operation>PROPERTY</operation>","<operation>UNKNOWN</operation>"));
        String extra="<step><id>"+second+"</id><operation>FINANCIAL</operation><dependsOn>"+id+"</dependsOn></step>";
        valid("WorkflowRequest",w.replace("</WorkflowRequest>",extra+"</WorkflowRequest>"));
        bad("WorkflowRequest",w.replace("</WorkflowRequest>",extra.replace(second,id)+"</WorkflowRequest>"));
        bad("WorkflowRequest",w.replace("</step>","<dependsOn>"+second+"</dependsOn></step>").replace("</WorkflowRequest>",extra+"</WorkflowRequest>"));
        String response=fixture("WorkflowResponse");bad("WorkflowResponse",response.replace("<step><id>"+id+"</id><status>SUCCESS","<step><id>"+id+"</id><status>FAILED"));
    }
    public static void capabilityDiscriminator() throws Exception {
        String p=fixture("PersianExtractionRequest");
        bad("PersianExtractionRequest",p.replace("code=\"ENTITY_EXTRACTION\"","code=\"TEXT_EXPLANATION\""));
        bad("PersianExtractionRequest",p.replace("</payload>","<provider>openai</provider></payload>"));
        bad("PersianExtractionRequest",p.replace("</payload>","<prompt>raw</prompt></payload>"));
        bad("PersianExtractionRequest",p.replace("</payload>","<apiKey>synthetic</apiKey></payload>"));
    }
    public static void extensionBoundary() throws Exception {
        String s=fixture("FeasibilityPreviewRequest");valid("FeasibilityPreviewRequest",s);
        bad("FeasibilityPreviewRequest",s.replace("feasibility-preview/v1","unknown/v1"));
        bad("FeasibilityPreviewRequest",s.replace("</FeasibilityPreviewRequest>","<rawPayload>unsafe</rawPayload></FeasibilityPreviewRequest>"));
    }
    public static void immutablePort(){
        byte[] raw={1,2};var q=new AiCapabilityPort.Invocation(AiCapabilityPort.Code.ENTITY_EXTRACTION,"1.0",raw);
        raw[0]=9;check(q.xml()[0]==1);q.xml()[0]=8;check(q.xml()[0]==1);
        var r=new AiCapabilityPort.Result(AiCapabilityPort.Status.SUCCESS,"SUCCESS",raw);
        raw[0]=7;check(r.xml()[0]==9);r.xml()[0]=6;check(r.xml()[0]==9);
        deny(()->new AiCapabilityPort.Invocation(AiCapabilityPort.Code.ENTITY_EXTRACTION,"2.0",raw));
        deny(()->new AiCapabilityPort.Result(AiCapabilityPort.Status.DISABLED,"AI_CAPABILITY_NOT_ENABLED",raw));
        deny(()->new AiCapabilityPort.Result(AiCapabilityPort.Status.SUCCESS,"SUCCESS",null));
    }
    public static void main(String[] args) throws Exception {
        registryAndFixtures();System.out.println("[PASS] registryAndFixtures");
        unknownIdentity();System.out.println("[PASS] unknownIdentity");
        malformedAndExtraFields();System.out.println("[PASS] malformedAndExtraFields");
        externalResources();System.out.println("[PASS] externalResources");
        sizeAndEncoding();System.out.println("[PASS] sizeAndEncoding");
        scopeAndHeader();System.out.println("[PASS] scopeAndHeader");
        numericAndCurrency();System.out.println("[PASS] numericAndCurrency");
        evidenceTrust();System.out.println("[PASS] evidenceTrust");
        statusAndClarification();System.out.println("[PASS] statusAndClarification");
        workflowDag();System.out.println("[PASS] workflowDag");
        capabilityDiscriminator();System.out.println("[PASS] capabilityDiscriminator");
        extensionBoundary();System.out.println("[PASS] extensionBoundary");
        immutablePort();System.out.println("[PASS] immutablePort");
        System.out.println("[PASS] 13 independent JDK contract checks; 40 positive fixtures and per-root rejection exercised.");
    }
}

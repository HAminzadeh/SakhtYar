package com.sakhtyar.agentcontracts;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.w3c.dom.*;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/** Inactive PRE-01 contract/fixture gate. Structural validity is never authorization.
 * No caller-supplied paths, network resolver, production bean or domain dependency.
 * PRE-02 will add typed codecs, canonicalization, and full semantic validation.
 */
public final class ContractSchemas {
    public static final String VERSION = "1.0";
    public static final String BASE = "https://sakhtyar.ir/contracts/";
    public static final String COMMON = BASE + "common/v1";
    public static final int MAX_BYTES = 65536;
    private static final String RESOURCE = "/contracts/pre01/";
    public enum Direction { REQUEST, RESPONSE }
    public record Key(QName root, String version, Direction direction) {
        public Key { Objects.requireNonNull(root); Objects.requireNonNull(version); Objects.requireNonNull(direction); }
    }
    public record Descriptor(Key key, String schemaResource, String owner) {}
    /** Declared metadata only; not a security principal, approval, ACL, or trusted execution context. */
    public record DeclaredHeader(UUID requestId, UUID correlationId, UUID caseId, UUID conversationId,
                                 String scope, String locale, String caller, UUID causationId,
                                 UUID workspaceId, UUID runId) {}
    public record ValidatedEnvelope(Key key, DeclaredHeader header) {}
    private static final Map<Key,Descriptor> REGISTRY = registry();
    private static Map<Key,Descriptor> registry() {
        Map<Key,Descriptor> entries = new LinkedHashMap<>();
        register(entries, "agent", "agent-v1.xsd", "PersianRequest", "PersianResponse", "PropertyRequest", "PropertyResponse", "MunicipalityRequest", "MunicipalityResponse", "ValuationRequest", "ValuationResponse", "ConstructionRequest", "ConstructionResponse", "FinancialRequest", "FinancialResponse", "LegalRequest", "LegalResponse", "ContractRequest", "ContractResponse", "MatchingRequest", "MatchingResponse", "ResearchRequest", "ResearchResponse");
        register(entries, "capability", "capability-v1.xsd", "PersianExtractionRequest", "PersianExtractionResponse", "FinancialExplanationRequest", "FinancialExplanationResponse", "IntentDetectionRequest", "IntentDetectionResponse", "TextSummarizationRequest", "TextSummarizationResponse", "TextClassificationRequest", "TextClassificationResponse", "QuestionGenerationRequest", "QuestionGenerationResponse", "ResponseGenerationRequest", "ResponseGenerationResponse", "InconsistencyDetectionRequest", "InconsistencyDetectionResponse");
        register(entries, "workflow", "workflow-v1.xsd", "WorkflowRequest", "WorkflowResponse");
        register(entries, "feasibility-preview", "feasibility-preview-v1.xsd", "FeasibilityPreviewRequest", "FeasibilityPreviewResponse");
        return Collections.unmodifiableMap(entries);
    }
    private static void register(Map<Key,Descriptor> entries, String family, String schema, String... roots) {
        for (String root : roots) {
            var key = new Key(new QName(BASE + family + "/v1", root), VERSION,
                    root.endsWith("Request") ? Direction.REQUEST : Direction.RESPONSE);
            var descriptor = new Descriptor(key, RESOURCE + schema,
                    family.equals("feasibility-preview") ? "feasibility" : "agent-contracts");
            if (entries.putIfAbsent(key, descriptor) != null) throw new IllegalStateException("DUPLICATE_CONTRACT");
        }
    }
    public static Map<Key,Descriptor> descriptors() { return REGISTRY; }
    public static Descriptor require(Key key) {
        var descriptor = REGISTRY.get(key);
        if (descriptor == null) throw rejected("UNKNOWN_CONTRACT");
        return descriptor;
    }
    private static final class Compiled { static final Schema SCHEMA = compile(); }
    private static Schema compile() {
        // Compile all five reviewed local resources as one closed grammar set.
        String[] files = {"common-v1.xsd", "agent-v1.xsd", "capability-v1.xsd", "workflow-v1.xsd", "feasibility-preview-v1.xsd"};
        try {
            var factory = SchemaFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            // No resolver may retrieve another resource. All imports are supplied below.
            factory.setResourceResolver((type, namespace, publicId, systemId, baseUri) -> {
                throw rejected("EXTERNAL_SCHEMA_FORBIDDEN");
            });
            var sources = new StreamSource[files.length];
            for (int i=0; i<files.length; i++) {
                try (InputStream input = ContractSchemas.class.getResourceAsStream(RESOURCE + files[i])) {
                    if (input == null) throw rejected("SCHEMA_RESOURCE_MISSING");
                    byte[] data = input.readNBytes(262145);
                    if (data.length > 262144) throw rejected("SCHEMA_RESOURCE_TOO_LARGE");
                    sources[i] = new StreamSource(new ByteArrayInputStream(data), "urn:sakhtyar:pre01:" + files[i]);
                }
            }
            return factory.newSchema(sources);
        } catch (Exception ex) { throw new IllegalStateException("CONTRACT_SCHEMA_COMPILE_FAILED", ex); }
    }
    public static void compileAll() { Objects.requireNonNull(Compiled.SCHEMA); }
    public static ValidatedEnvelope validate(byte[] xml, Key expected) {
        require(expected);
        if (xml == null || xml.length == 0 || xml.length > MAX_BYTES) throw rejected("XML_SIZE");
        byte[] copy = xml.clone();
        // Explicit UTF-8 only; reject BOM and incompatible encoding declarations.
        String text;
        try { text = java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(copy)).toString(); }
        catch (java.nio.charset.CharacterCodingException ex) { throw rejected("XML_ENCODING"); }
        if (text.startsWith("\uFEFF") || text.indexOf('\u0000') >= 0) throw rejected("XML_ENCODING");
        if (text.startsWith("<?xml")) {
            int end = text.indexOf("?>");
            if (end < 0 || end > 256) throw rejected("XML_DECLARATION");
            String declaration = text.substring(0,end+2);
            if (declaration.matches("(?s).*\\bencoding\\s*=.*") && !declaration.matches("(?s).*\\bencoding\\s*=\\s*(['\"])UTF-8\\1.*")) throw rejected("XML_ENCODING");
            if (!declaration.matches("(?s).*\\bversion\\s*=\\s*(['\"])1\\.0\\1.*")) throw rejected("XML_VERSION");
        }
        try {
            var f = DocumentBuilderFactory.newDefaultNSInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setAttribute("jdk.xml.maxElementDepth", "32");
            f.setAttribute("jdk.xml.elementAttributeLimit", "24");
            var builder = f.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> { throw new SAXException("XML_EXTERNAL_ENTITY"); });
            builder.setErrorHandler(new DefaultHandler() {
                @Override public void warning(SAXParseException ex) throws SAXException { throw ex; }
                @Override public void error(SAXParseException ex) throws SAXException { throw ex; }
                @Override public void fatalError(SAXParseException ex) throws SAXException { throw ex; }
            });
            // The input is already bounded, DTD/entity expansion disabled, and depth/attributes bounded in parser.
            var source = new org.xml.sax.InputSource(new java.io.StringReader(text));
            Document document = builder.parse(source);
            if (!"1.0".equals(document.getXmlVersion())) throw rejected("XML_VERSION");
            for(Node n=document.getFirstChild();n!=null;n=n.getNextSibling())
                if(n.getNodeType()==Node.PROCESSING_INSTRUCTION_NODE)throw rejected("XML_NODE_FORBIDDEN");
            Element root = document.getDocumentElement();
            checkBounds(root,0,new int[1]);
            if (!expected.root().equals(new QName(root.getNamespaceURI()==null ? "" : root.getNamespaceURI(),root.getLocalName()))
                || !expected.version().equals(root.getAttribute("version"))) throw rejected("CONTRACT_IDENTITY_MISMATCH");
            var validator = Compiled.SCHEMA.newValidator();
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            validator.setResourceResolver((type, namespace, publicId, systemId, baseUri) -> { throw rejected("EXTERNAL_SCHEMA_FORBIDDEN"); });
            validator.validate(new DOMSource(document));
            DeclaredHeader header = readHeader(root);
            semantic(root, header, expected.direction());
            return new ValidatedEnvelope(expected,header);
        } catch (ContractRejected ex) { throw ex; }
        catch (Exception ex) { throw rejected("XML_CONTRACT_INVALID"); }
    }
    private static void checkBounds(Element node,int depth,int[] count) {
        if (depth>=32 || ++count[0]>2048 || node.getAttributes().getLength()>24) throw rejected("XML_STRUCTURE_LIMIT");
        if ("http://www.w3.org/2001/XInclude".equals(node.getNamespaceURI())) throw rejected("XML_XINCLUDE");
        for (int i=0;i<node.getAttributes().getLength();i++) {
            Node attr=node.getAttributes().item(i);
            if (XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI.equals(attr.getNamespaceURI())) throw rejected("XML_SCHEMA_HINT_FORBIDDEN");
            if (attr.getNodeValue().length()>8192) throw rejected("XML_ATTRIBUTE_LIMIT");
        }
        int chars=0;
        for (Node child=node.getFirstChild();child!=null;child=child.getNextSibling()) {
            if (child instanceof Element e) checkBounds(e,depth+1,count);
            else if (child.getNodeType()==Node.TEXT_NODE || child.getNodeType()==Node.CDATA_SECTION_NODE) {
                chars+=child.getNodeValue().length(); if(chars>8192)throw rejected("XML_TEXT_LIMIT");
            } else if (child.getNodeType()!=Node.COMMENT_NODE) throw rejected("XML_NODE_FORBIDDEN");
        }
    }
    private static List<Element> elements(Element p,String ns,String name) {
        List<Element> out=new ArrayList<>();
        for(Node n=p.getFirstChild();n!=null;n=n.getNextSibling()) if(n instanceof Element e && Objects.equals(ns,e.getNamespaceURI()) && name.equals(e.getLocalName())) out.add(e);
        return out;
    }
    private static Element one(Element p,String ns,String name) { var list=elements(p,ns,name);return list.isEmpty()?null:list.getFirst(); }
    private static String value(Element p,String ns,String name) { var e=one(p,ns,name); return e==null?null:e.getTextContent(); }
    private static UUID uuid(Element p,String name) { String s=value(p,COMMON,name);return s==null?null:UUID.fromString(s); }
    private static DeclaredHeader readHeader(Element root) {
        Element h=one(root,root.getNamespaceURI(),"header");
        return new DeclaredHeader(uuid(h,"requestId"),uuid(h,"correlationId"),uuid(h,"caseId"),uuid(h,"conversationId"),value(h,COMMON,"scope"),value(h,COMMON,"locale"),value(h,COMMON,"caller"),uuid(h,"causationId"),uuid(h,"workspaceId"),uuid(h,"runId"));
    }
    /** Only compares against metadata supplied by an already-authorized server adapter. Not ACL. */
    public static void requireDeclaredMatch(ValidatedEnvelope actual, DeclaredHeader serverExpected) {
        if (actual==null || serverExpected==null || !actual.header().equals(serverExpected)) throw rejected("DECLARED_HEADER_MISMATCH");
    }
    /** PRE-01 never authorizes approval-dependent execution. */
    public static void requireApprovalAuthority() { throw rejected("APPROVAL_AUTHORITY_NOT_WIRED"); }
    public static BigDecimal explicitTomanToIrr(BigDecimal toman) { return Objects.requireNonNull(toman).multiply(BigDecimal.TEN); }
    private static void semantic(Element root,DeclaredHeader h,Direction direction) {
        String ns=root.getNamespaceURI(), name=root.getLocalName();
        if ("TEST".equals(h.scope())) { if(h.workspaceId()==null||h.runId()==null)throw rejected("TEST_SCOPE_REQUIRED"); }
        else if(h.workspaceId()!=null||h.runId()!=null)throw rejected("REAL_SCOPE_CONFLICT");
        if(h.caseId()==null && !Set.of("PersianRequest","PersianResponse","PropertyRequest","PropertyResponse","PersianExtractionRequest","PersianExtractionResponse").contains(name)) throw rejected("CASE_REQUIRED");
        Set<UUID> evidenceIds=new HashSet<>();
        for(Element e:elements(root,ns,"evidence")) {
            if(!evidenceIds.add(uuid(e,"id")))throw rejected("DUPLICATE_EVIDENCE");
            String source=value(e,COMMON,"sourceType"),verification=value(e,COMMON,"verification");
            if(Set.of("MODEL_PROPOSAL","USER_ASSERTED","RULE_EXTRACTION").contains(source)&&"VERIFIED".equals(verification))throw rejected("UNTRUSTED_EVIDENCE_STATUS");
            String from=value(e,COMMON,"validFrom"),until=value(e,COMMON,"validUntil");
            Instant.parse(value(e,COMMON,"observedAt"));
            if(from!=null&&until!=null&&!Instant.parse(from).isBefore(Instant.parse(until)))throw rejected("EVIDENCE_VALIDITY_RANGE");
        }
        if(direction==Direction.RESPONSE && !ns.equals(BASE+"workflow/v1")&&!ns.equals(BASE+"feasibility-preview/v1")) {
            String status=value(root,ns,"status");Element payload=one(root,ns,"payload");
            var issues=elements(root,ns,"issue");var clarification=elements(root,ns,"clarification");
            boolean hasError=issues.stream().anyMatch(e->"ERROR".equals(value(e,COMMON,"severity")));
            if("SUCCESS".equals(status)&&(payload==null||!hasElement(payload)||hasError||!clarification.isEmpty()))throw rejected("SUCCESS_STATUS_CONFLICT");
            if("FAILED".equals(status)&&(!hasError||payload!=null))throw rejected("FAILED_STATUS_CONFLICT");
            if("NEEDS_INPUT".equals(status)&&issues.isEmpty()&&clarification.isEmpty())throw rejected("MISSING_DIAGNOSTIC");
        }
        if(ns.equals(BASE+"capability/v1") && name.equals("InconsistencyDetectionRequest")) {
            Element payload=one(root,ns,"payload");String field=value(payload,ns,"field"),unit=value(payload,ns,"unit");
            String expectedUnit=switch(field){case "landAreaM2" -> "M2";case "frontageM" -> "M";case "existingFloors" -> "COUNT";default -> throw rejected("UNKNOWN_NUMERIC_FIELD");};
            if(!expectedUnit.equals(unit))throw rejected("NUMERIC_UNIT_MISMATCH");
            for(String key:List.of("first","second")){
                BigDecimal v=new BigDecimal(value(payload,ns,key));
                if(v.signum()<0||("COUNT".equals(unit)&&(v.stripTrailingZeros().scale()>0||v.compareTo(BigDecimal.valueOf(1000000000))>0)))throw rejected("NUMERIC_RANGE_INVALID");
            }
        }
        if(ns.equals(BASE+"workflow/v1")) checkWorkflow(root,ns,direction);
    }
    private static boolean hasElement(Element element){for(Node n=element.getFirstChild();n!=null;n=n.getNextSibling())if(n instanceof Element)return true;return false;}
    private static void checkWorkflow(Element root,String ns,Direction direction) {
        Map<String,Set<String>> dependencies=new LinkedHashMap<>();
        Set<String> statuses=new HashSet<>();
        for(Element step:elements(root,ns,"step")) {
            String id=value(step,ns,"id");Set<String> deps=new LinkedHashSet<>();
            for(Element dep:elements(step,ns,"dependsOn"))if(!deps.add(dep.getTextContent()))throw rejected("DUPLICATE_DEPENDENCY");
            if(dependencies.putIfAbsent(id,deps)!=null)throw rejected("DUPLICATE_STEP");
            if(direction==Direction.REQUEST && !Set.of("PERSIAN","PROPERTY","MUNICIPALITY","VALUATION","CONSTRUCTION","FINANCIAL","LEGAL","CONTRACT","MATCHING","RESEARCH").contains(value(step,ns,"operation")))throw rejected("UNKNOWN_OPERATION");
            if(direction==Direction.RESPONSE)statuses.add(value(step,ns,"status"));
        }
        Set<String> visited=new HashSet<>(),active=new HashSet<>();
        for(String id:dependencies.keySet())visit(id,dependencies,visited,active);
        if(direction==Direction.RESPONSE && "SUCCESS".equals(value(root,ns,"status")) && !statuses.equals(Set.of("SUCCESS")))throw rejected("WORKFLOW_STATUS_CONFLICT");
    }
    private static void visit(String id,Map<String,Set<String>> graph,Set<String> done,Set<String> active) {
        if(done.contains(id))return;
        if(!graph.containsKey(id)||!active.add(id))throw rejected("WORKFLOW_DEPENDENCY_INVALID");
        for(String dep:graph.get(id))visit(dep,graph,done,active);
        active.remove(id);done.add(id);
    }
    public static final class ContractRejected extends IllegalArgumentException { private ContractRejected(String code){super(code);} }
    private static ContractRejected rejected(String code){return new ContractRejected(code);}
}

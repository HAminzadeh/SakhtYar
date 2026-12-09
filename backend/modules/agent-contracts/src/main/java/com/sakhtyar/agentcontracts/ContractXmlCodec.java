package com.sakhtyar.agentcontracts;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.stream.*;
import java.security.MessageDigest;
import javax.xml.crypto.OctetStreamData;
import javax.xml.crypto.dsig.*;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;

/** Bounded, immutable structural codec; existing XSD and semantic gate remains authoritative.
 * No claim of domain DTO parity. Prefixes and comments are not semantic DTO fields.
 */
public final class ContractXmlCodec {
    private ContractXmlCodec() {}
    public sealed interface Part permits Text, Element {}
    public record Text(String value) implements Part { public Text { Objects.requireNonNull(value); if(value.length()>8192)throw invalid(); } @Override public String toString(){return "Text[redacted]";} }
    public record Element(QName name, Map<QName,String> attributes, List<Part> parts) implements Part {
        public Element { Objects.requireNonNull(name); attributes=Map.copyOf(attributes); parts=List.copyOf(parts); if(attributes.size()>24||parts.size()>4096)throw invalid(); }
        @Override public String toString(){return "Element["+name+", content redacted]";}
        public List<Element> children(){return parts.stream().filter(Element.class::isInstance).map(Element.class::cast).toList();}
        public Element child(String local){var a=children().stream().filter(n->n.name().getLocalPart().equals(local)).toList();if(a.size()!=1)throw invalid();return a.getFirst();}
        public String text(){if(parts.stream().anyMatch(Element.class::isInstance))throw invalid();return String.join("",parts.stream().map(p->((Text)p).value()).toList());}
    }
    public record Message(ContractSchemas.Key key, ContractSchemas.DeclaredHeader header, Element root){public Message{Objects.requireNonNull(key);Objects.requireNonNull(header);Objects.requireNonNull(root);}}
    public record Digests(String rawSha256,String canonicalSha256,String algorithm){}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("XML_CODEC_REJECTED");}
    private static final class Frame { final QName name; final Map<QName,String> attrs; final List<Part> parts=new ArrayList<>();int chars;Frame(QName n,Map<QName,String>a){name=n;attrs=a;} Element freeze(){return new Element(name,attrs,parts);} }
    public static Message decode(byte[] input, ContractSchemas.Key expected){
        if(input==null||input.length==0||input.length>ContractSchemas.MAX_BYTES)throw invalid();
        byte[] raw=input.clone();
        XMLStreamReader r=null;
        try {
            String str=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
            if(str.startsWith("\ufeff"))throw invalid();
            var f=XMLInputFactory.newDefaultFactory();
            f.setProperty(XMLInputFactory.SUPPORT_DTD,false);f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
            f.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD,""); f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES,true);
            f.setXMLResolver((a,b,c,d)->{throw new XMLStreamException("EXTERNAL_RESOURCE_FORBIDDEN");});
            r=f.createXMLStreamReader(new StringReader(str));
            if(r.getVersion()!=null&&!r.getVersion().equals("1.0"))throw invalid();
            if(r.getCharacterEncodingScheme()!=null&&!r.getCharacterEncodingScheme().equalsIgnoreCase("UTF-8"))throw invalid();
            Deque<Frame> stack=new ArrayDeque<>();Element root=null;int count=0;
            while(r.hasNext()){
                int event=r.next();
                switch(event){
                    case XMLStreamConstants.START_ELEMENT -> {
                        if(++count>2048||stack.size()>=32||r.getAttributeCount()+r.getNamespaceCount()>24||"http://www.w3.org/2001/XInclude".equals(r.getNamespaceURI()))throw invalid();
                        Map<QName,String> attrs=new LinkedHashMap<>();
                        for(int i=0;i<r.getAttributeCount();i++){QName q=r.getAttributeName(i);String v=r.getAttributeValue(i);if(!q.getNamespaceURI().isEmpty()||v.length()>8192)throw invalid();attrs.put(q,v);}
                        stack.push(new Frame(r.getName(),attrs));
                    }
                    case XMLStreamConstants.CHARACTERS,XMLStreamConstants.CDATA,XMLStreamConstants.SPACE -> {
                        if(stack.isEmpty()){if(!r.isWhiteSpace())throw invalid();break;}
                        Frame frame=stack.peek();String text=r.getText();frame.chars+=text.length();if(frame.chars>8192)throw invalid();
                        if(!text.isEmpty()) {if(!frame.parts.isEmpty()&&frame.parts.getLast() instanceof Text last){frame.parts.set(frame.parts.size()-1,new Text(last.value()+text));}else frame.parts.add(new Text(text));}
                    }
                    case XMLStreamConstants.END_ELEMENT -> {Element e=stack.pop().freeze();if(stack.isEmpty()){if(root!=null)throw invalid();root=e;}else stack.peek().parts.add(e);}
                    case XMLStreamConstants.DTD,XMLStreamConstants.ENTITY_REFERENCE,XMLStreamConstants.PROCESSING_INSTRUCTION -> throw invalid();
                    default -> { }
                }
            }
            if(root==null||!stack.isEmpty())throw invalid();
            var validated=ContractSchemas.validate(raw,expected);
            return new Message(expected,validated.header(),root);
        }catch(Exception e){throw invalid();}finally{if(r!=null)try{r.close();}catch(XMLStreamException ignored){}}
    }
    public static byte[] encode(Message msg){
        Objects.requireNonNull(msg);
        try{
            var out=new BoundedOutput();var writer=XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(out,"UTF-8");
            try{writer.writeStartDocument("UTF-8","1.0");write(writer,msg.root(),0,new int[1]);writer.writeEndDocument();writer.flush();}finally{writer.close();}
            byte[] raw=out.toByteArray();var actual=decode(raw,msg.key());if(!actual.header().equals(msg.header())||!actual.root().equals(msg.root()))throw invalid();return raw;
        }catch(Exception e){throw invalid();}
    }
    private static final class BoundedOutput extends ByteArrayOutputStream {
        @Override public synchronized void write(int b){if(count>=ContractSchemas.MAX_BYTES)throw invalid();super.write(b);}
        @Override public synchronized void write(byte[] b,int off,int n){if(n<0||n>ContractSchemas.MAX_BYTES-count)throw invalid();super.write(b,off,n);}
    }
    private static void write(XMLStreamWriter w,Element e,int depth,int[] count)throws XMLStreamException{
        if(depth>=32||++count[0]>2048)throw invalid();String ns=e.name().getNamespaceURI();
        if(!Set.of(ContractSchemas.COMMON,ContractSchemas.BASE+"agent/v1",ContractSchemas.BASE+"capability/v1",ContractSchemas.BASE+"workflow/v1",ContractSchemas.BASE+"feasibility-preview/v1").contains(ns))throw invalid();
        String prefix=ns.equals(ContractSchemas.COMMON)?"c":"m";
        w.writeStartElement(prefix,e.name().getLocalPart(),ns);w.writeNamespace(prefix,ns);
        for(var a:e.attributes().entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(QName::toString))).toList()){
            if(!a.getKey().getNamespaceURI().isEmpty()||a.getValue().length()>8192)throw invalid();w.writeAttribute(a.getKey().getLocalPart(),a.getValue());}
        int chars=0;for(Part p:e.parts()){if(p instanceof Element child)write(w,child,depth+1,count);else {String text=((Text)p).value();chars+=text.length();if(chars>8192)throw invalid();w.writeCharacters(text);}}w.writeEndElement();
    }
    /** W3C C14N 1.1 without comments via JDK XMLDSig provider. Not a signature or semantic equivalence. */
    public static Digests digests(byte[] input,ContractSchemas.Key key){
        if(input==null||input.length>ContractSchemas.MAX_BYTES)throw invalid();byte[] raw=input.clone();decode(raw,key);
        try{
            var service=TransformService.getInstance(CanonicalizationMethod.INCLUSIVE_11,"DOM");
            service.init((TransformParameterSpec)null);
            var result=service.transform(new OctetStreamData(new ByteArrayInputStream(raw)),null);
            if(!(result instanceof OctetStreamData canonical))throw invalid();
            try(var in=canonical.getOctetStream()) { byte[] bytes=in.readNBytes(524289);if(bytes.length>524288)throw invalid();return new Digests(hash(raw),hash(bytes),CanonicalizationMethod.INCLUSIVE_11); }
        }catch(Exception e){throw invalid();}
    }
    public static String hash(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException("SHA256_UNAVAILABLE");}}
}

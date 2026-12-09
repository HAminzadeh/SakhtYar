package com.sakhtyar.agentcontracts;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.math.BigDecimal;
import static com.sakhtyar.agentcontracts.ContractXmlCodec.*;
public final class ContractCodecChecks {
 static void check(boolean b){if(!b)throw new AssertionError("PRE02_CHECK_FAILED");}
 static void deny(Runnable r){try{r.run();}catch(IllegalArgumentException|IllegalStateException e){return;}throw new AssertionError("EXPECTED_DENY");}
 static ContractSchemas.Key key(String n){return ContractSchemas.descriptors().keySet().stream().filter(k->k.root().getLocalPart().equals(n)).findFirst().orElseThrow();}
 static byte[] fixture(String n)throws Exception{try(var in=ContractCodecChecks.class.getResourceAsStream("/pre01/fixtures/"+n+".xml")){return Objects.requireNonNull(in).readAllBytes();}}
 static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
 static String text(byte[] b){return new String(b,StandardCharsets.UTF_8);}
 public static void roundTrip()throws Exception{for(var k:ContractSchemas.descriptors().keySet()){var m=decode(fixture(k.root().getLocalPart()),k);check(m.equals(decode(encode(m),k)));check(Arrays.equals(encode(m),encode(m)));}}
 public static void security()throws Exception{var k=key("PropertyRequest");String s=text(fixture("PropertyRequest"));for(String v:List.of(s.replace("?>","?><!DOCTYPE PropertyRequest>"),s.replace("?>","?><?unsafe test?>"),s.replace("UTF-8","UTF-16"),"\ufeff"+s,s.replace("</payload>","<x>".repeat(35)+"</x>".repeat(35)+"</payload>"),s.replace("</payload>","<xi:include xmlns:xi='http://www.w3.org/2001/XInclude' href='file:///missing-fixture'/></payload>"),s.replace("version=\"1.0\">","version=\"2.0\">"))){deny(()->decode(bytes(v),k));}deny(()->decode(new byte[65537],k));deny(()->decode(new byte[]{(byte)0xc3,0x28},k));}
 public static void immutable()throws Exception{var m=decode(fixture("PropertyRequest"),key("PropertyRequest"));try{m.root().parts().clear();throw new AssertionError();}catch(UnsupportedOperationException ok){}try{m.root().attributes().clear();throw new AssertionError();}catch(UnsupportedOperationException ok){}check(!m.root().toString().contains("500.125"));}
 public static void canonicalKnown()throws Exception{var k=key("PropertyRequest");byte[] b=fixture("PropertyRequest");var d=digests(b,k);check(d.canonicalSha256().equals("21abb44ca6cd5f287d9db992f979093c93e21f162d131a03644d1b6aa16c85b3"));check(d.algorithm().equals("http://www.w3.org/2006/12/xml-c14n11"));check(!d.rawSha256().equals(d.canonicalSha256()));}
 public static void canonicalCommentsAndOrder()throws Exception{var k=key("PersianExtractionRequest");String s=text(fixture("PersianExtractionRequest"));var d=digests(bytes(s),k);String changed=s.replace("version=\"1.0\" code=\"ENTITY_EXTRACTION\"","code=\"ENTITY_EXTRACTION\" version=\"1.0\"").replace("<payload>","<!--fixture--><payload>");var e=digests(bytes(changed),k);check(!d.rawSha256().equals(e.rawSha256()));check(d.canonicalSha256().equals(e.canonicalSha256()));check(!d.canonicalSha256().equals(digests(bytes(s.replace("داده مصنوعی","داده  مصنوعی")),k).canonicalSha256()));}
 public static void concurrency()throws Exception{var k=key("PropertyRequest");byte[] b=fixture("PropertyRequest");try(var pool=Executors.newFixedThreadPool(4)){var tasks=new ArrayList<Callable<Boolean>>();for(int i=0;i<16;i++)tasks.add(()->decode(b,k).equals(decode(encode(decode(b,k)),k)));for(var f:pool.invokeAll(tasks))check(f.get());}}
 public static void binding()throws Exception{var m=decode(fixture("PropertyRequest"),key("PropertyRequest"));var h=m.header();var forged=new ContractSchemas.DeclaredHeader(h.requestId(),h.correlationId(),UUID.randomUUID(),h.conversationId(),h.scope(),h.locale(),h.caller(),h.causationId(),h.workspaceId(),h.runId());deny(()->encode(new Message(m.key(),forged,m.root())));}
 public static void typedProjection()throws Exception{var t=TypedExtraction.decode(fixture("PersianExtractionResponse"));check(t.landAreaM2().equals(new BigDecimal("500.125")));check(t.existingFloors()==2);check(t.envelope().root().children().stream().anyMatch(x->x.name().getLocalPart().equals("evidence")));}
 public static void main(String[] args)throws Exception{roundTrip();security();immutable();canonicalKnown();canonicalCommentsAndOrder();concurrency();binding();typedProjection();System.out.println("[PASS] 8 independent codec checks");}
}

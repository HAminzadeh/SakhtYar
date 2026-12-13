package com.sakhtyar.document.intelligence;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

/** Dependency-free verification, also invoked by JUnit. */
public final class Ai08AdvancedCoreSelfTest {
    private static int passed;
    private static void test(String name,Runnable r){r.run();passed++;System.out.println("[PASS] "+name);}
    private static void check(boolean value){if(!value)throw new AssertionError("Assertion failed");}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException|IllegalStateException ex){return;}throw new AssertionError("Expected rejection");}
    public static void main(String[] args){
        passed=0;
        String key=Base64.getEncoder().encodeToString(new byte[32]); // synthetic test key only
        DocumentDraftCrypto c=new DocumentDraftCrypto(key);byte[] plain="قرارداد مصنوعی ۳۰ تومان".getBytes(StandardCharsets.UTF_8);
        String sha=DocumentDraftCrypto.sha256(plain);UUID job=UUID.randomUUID(),doc=UUID.randomUUID();String bind=DocumentIntelligenceRules.binding(job,doc,sha,"draft");
        byte[] cipher=c.seal(plain,bind);
        test("AES-GCM round trip",()->check(Arrays.equals(plain,c.open(cipher,bind,sha))));
        test("wrong key length",()->reject(()->new DocumentDraftCrypto("YWJj")));
        test("unique nonce",()->check(!Arrays.equals(cipher,c.seal(plain,bind))));
        test("ciphertext tamper",()->{byte[] b=cipher.clone();b[b.length-1]^=1;reject(()->c.open(b,bind,sha));});
        test("cross-document replay",()->reject(()->c.open(cipher,DocumentIntelligenceRules.binding(job,UUID.randomUUID(),sha,"draft"),sha)));
        test("cross-job replay",()->reject(()->c.open(cipher,DocumentIntelligenceRules.binding(UUID.randomUUID(),doc,sha,"draft"),sha)));
        test("review purpose binding",()->reject(()->c.open(cipher,DocumentIntelligenceRules.binding(job,doc,sha,"review"),sha)));
        test("digest binding",()->reject(()->c.open(cipher,bind,"0".repeat(64))));
        test("bounded clear payload",()->reject(()->c.seal(new byte[DocumentDraftCrypto.MAX_BYTES+1],bind)));
        test("supported MIME",()->check(".pdf".equals(DocumentIntelligenceRules.suffix("application/pdf"))));
        test("unsupported MIME",()->reject(()->DocumentIntelligenceRules.suffix("application/zip")));
        test("invalid source hash",()->reject(()->DocumentIntelligenceRules.requireHash("not-a-hash")));
        test("transient retry",()->check(DocumentIntelligenceRules.retryable("FAILED","IO_FAILED",2)));
        test("no quarantine retry",()->check(!DocumentIntelligenceRules.retryable("FAILED","QUARANTINED_OR_INVALID_SOURCE",1)));
        test("attempt limit",()->check(!DocumentIntelligenceRules.retryable("CANCELLED",null,3)));
        test("corrections allowlist",()->reject(()->DocumentIntelligenceRules.corrections(Map.of("publish","true"))));
        test("review draft only",()->check("ACCEPTED".equals(DocumentIntelligenceRules.decision("ACCEPT_DRAFT"))));
        test("publication decision rejected",()->reject(()->DocumentIntelligenceRules.decision("PUBLISH")));
        System.out.println("AI08_JAVA_CORE_RESULT passed="+passed);
    }
}

package com.sakhtyar.aiinteractionhistory;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.jupiter.api.Assertions.*;

class HistoryPhase3SecurityTest {
    @Test void metadataOnlyDoesNotRetainTextOrToolInput() {
        var p=HistoryContentPolicy.metadataOnly();
        for(var op:HistoryContentPolicy.Operation.values()) {
            assertNull(p.text(op,"synthetic confidential payload"));
            assertEquals(Map.of(),p.map(op,Map.of("data","synthetic")));
            assertNull(p.retentionUntil(op,Instant.EPOCH));
        }
    }
    @Test void fullContentAndMissingRetentionFailClosed() {
        var m=HistoryContentPolicy.Mode.METADATA_ONLY;
        assertThrows(IllegalArgumentException.class,()->new HistoryContentPolicy(HistoryContentPolicy.Mode.ENCRYPTED_FULL_CONTENT,m,m,30));
        assertThrows(IllegalArgumentException.class,()->new HistoryContentPolicy(HistoryContentPolicy.Mode.REDACTED_CONTENT,m,m,0));
    }
    @Test void persianDigitsSecretsAndCycles() {
        var r=new SensitiveDataRedactor();
        assertFalse(r.redactText("شماره ۰۹۱۲۳۴۵۶۷۸۹").contains("09123456789"));
        assertFalse(r.redactText("رمز عبور: synthetic secret words").contains("synthetic"));
        Map<String,Object> cyclic=new HashMap<>(); cyclic.put("self",cyclic); cyclic.put("reasoning_content","synthetic hidden material");
        var safe=r.redactMap(cyclic);
        assertEquals("[REDACTED]",safe.get("reasoning_content"));
        assertEquals(Map.of("_omitted",true),safe.get("self"));
        assertEquals("[OMITTED_NUMBER]",r.redactMap(Map.of("value",1234567890L)).get("value"));
    }
    @Test void cryptoAuthenticatesTraceAndSupportsRotation() throws Exception {
        byte[] a=new byte[32], b=new byte[32]; Arrays.fill(b,(byte)1);
        var crypto=new HistoryPayloadCrypto(v->switch(v){case "v1"->new SecretKeySpec(a,"AES");case "v2"->new SecretKeySpec(b,"AES");default->null;});
        var binding=new HistoryPayloadCrypto.Binding(UUID.randomUUID(),UUID.randomUUID(),"message","p1");
        byte[] data={1,2,3}; var one=crypto.encrypt(data,binding,"v1");
        assertArrayEquals(data,crypto.decrypt(one,binding));
        assertFalse(Arrays.equals(one.nonce(),crypto.encrypt(data,binding,"v1").nonce()));
        var wrong=new HistoryPayloadCrypto.Binding(UUID.randomUUID(),binding.eventId(),"message","p1");
        assertThrows(java.security.GeneralSecurityException.class,()->crypto.decrypt(one,wrong));
        assertThrows(java.security.GeneralSecurityException.class,()->crypto.encrypt(data,binding,"missing"));
        assertArrayEquals(data,crypto.decrypt(crypto.rotate(one,binding,"v2"),binding));
    }
}

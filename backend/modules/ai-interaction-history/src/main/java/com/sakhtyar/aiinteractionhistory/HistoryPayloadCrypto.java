package com.sakhtyar.aiinteractionhistory;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** AEAD primitive only. No raw-content recorder or production key provider is enabled. */
public final class HistoryPayloadCrypto {
    public interface KeyProvider { SecretKey resolve(String keyVersion) throws GeneralSecurityException; }
    public record Binding(UUID traceId, UUID eventId, String purpose, String policyVersion) {
        public Binding { Objects.requireNonNull(traceId); Objects.requireNonNull(eventId); code(purpose); code(policyVersion); }
    }
    public record Envelope(String keyVersion, byte[] nonce, byte[] ciphertext) {
        public Envelope {
            code(keyVersion); Objects.requireNonNull(nonce); Objects.requireNonNull(ciphertext);
            if(nonce.length!=12 || ciphertext.length<16 || ciphertext.length>1_048_592) throw new IllegalArgumentException("HISTORY_ENVELOPE_INVALID");
            nonce=nonce.clone(); ciphertext=ciphertext.clone();
        }
        @Override public byte[] nonce(){return nonce.clone();}
        @Override public byte[] ciphertext(){return ciphertext.clone();}
        @Override public String toString(){return "HistoryEnvelope[redacted]";}
    }
    private final KeyProvider keys;
    private final SecureRandom random = new SecureRandom();
    public HistoryPayloadCrypto(KeyProvider keys){this.keys=Objects.requireNonNull(keys);}
    private static void code(String value){if(value==null || !value.matches("[A-Za-z0-9_.-]{1,80}"))throw new IllegalArgumentException("HISTORY_CRYPTO_CODE_INVALID");}
    private static byte[] aad(Binding b,String version){return ("sakhtyar-history-v1|"+b.traceId()+"|"+b.eventId()+"|"+b.purpose()+"|"+b.policyVersion()+"|"+version).getBytes(StandardCharsets.UTF_8);}
    private Cipher cipher(int mode,String version,byte[] nonce,Binding binding) throws GeneralSecurityException {
        SecretKey key=keys.resolve(version);
        if(key==null || !"AES".equalsIgnoreCase(key.getAlgorithm())) throw new GeneralSecurityException("HISTORY_KEY_UNAVAILABLE");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode,key,new GCMParameterSpec(128,nonce)); cipher.updateAAD(aad(binding,version)); return cipher;
    }
    public Envelope encrypt(byte[] admittedPayload,Binding binding,String version) throws GeneralSecurityException {
        Objects.requireNonNull(admittedPayload); Objects.requireNonNull(binding); code(version);
        if(admittedPayload.length>1_048_576) throw new IllegalArgumentException("HISTORY_PAYLOAD_TOO_LARGE");
        byte[] nonce=new byte[12]; random.nextBytes(nonce);
        return new Envelope(version,nonce,cipher(Cipher.ENCRYPT_MODE,version,nonce,binding).doFinal(admittedPayload));
    }
    public byte[] decrypt(Envelope envelope,Binding binding) throws GeneralSecurityException {
        return cipher(Cipher.DECRYPT_MODE,envelope.keyVersion(),envelope.nonce(),binding).doFinal(envelope.ciphertext());
    }
    public Envelope rotate(Envelope old,Binding binding,String newVersion) throws GeneralSecurityException {
        byte[] clear=decrypt(old,binding);
        try{return encrypt(clear,binding,newVersion);}finally{java.util.Arrays.fill(clear,(byte)0);}
    }
}

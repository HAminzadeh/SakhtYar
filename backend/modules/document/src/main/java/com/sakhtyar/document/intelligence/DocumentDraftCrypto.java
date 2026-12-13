package com.sakhtyar.document.intelligence;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Separate case draft encryption; never store the key in source or in database rows. */
public final class DocumentDraftCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    private final SecretKeySpec key;
    public DocumentDraftCrypto(String encodedKey) {
        byte[] raw = null;
        try {
            raw = Base64.getDecoder().decode(encodedKey);
            if (raw.length != 32) throw new IllegalArgumentException();
            key = new SecretKeySpec(raw, "AES");
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("DOCUMENT_DRAFT_KEY_REQUIRED");
        } finally { if (raw != null) Arrays.fill(raw, (byte) 0); }
    }
    public byte[] seal(byte[] plaintext, String binding) {
        if (plaintext == null || plaintext.length == 0 || plaintext.length > MAX_BYTES)
            throw new IllegalArgumentException("DRAFT_SIZE_INVALID");
        byte[] nonce = new byte[NONCE_BYTES]; RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, nonce, binding);
            byte[] data = cipher.doFinal(plaintext);
            byte[] envelope = Arrays.copyOf(nonce, NONCE_BYTES + data.length);
            System.arraycopy(data, 0, envelope, NONCE_BYTES, data.length);
            return envelope;
        } catch (GeneralSecurityException ex) { throw new IllegalStateException("DRAFT_ENCRYPTION_FAILED"); }
    }
    public byte[] open(byte[] envelope, String binding, String expectedHash) {
        if (envelope == null || envelope.length < NONCE_BYTES + 17 || envelope.length > MAX_BYTES + NONCE_BYTES + 16)
            throw new IllegalStateException("DRAFT_ENVELOPE_INVALID");
        try {
            Cipher cipher = cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(envelope, NONCE_BYTES), binding);
            byte[] clear = cipher.doFinal(envelope, NONCE_BYTES, envelope.length - NONCE_BYTES);
            if (!sha256(clear).equals(expectedHash)) { Arrays.fill(clear, (byte) 0); throw new IllegalStateException("DRAFT_HASH_MISMATCH"); }
            return clear;
        } catch (GeneralSecurityException ex) { throw new IllegalStateException("DRAFT_AUTHENTICATION_FAILED"); }
    }
    private Cipher cipher(int mode, byte[] nonce, String binding) throws GeneralSecurityException {
        if (binding == null || binding.isBlank()) throw new IllegalArgumentException("DRAFT_BINDING_REQUIRED");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
    public static String sha256(byte[] input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input)); }
        catch (GeneralSecurityException ex) { throw new IllegalStateException("SHA256_UNAVAILABLE"); }
    }
}

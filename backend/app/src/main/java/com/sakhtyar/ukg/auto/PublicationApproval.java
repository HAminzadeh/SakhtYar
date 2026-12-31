package com.sakhtyar.ukg.auto;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.time.*;
import java.util.*;

/** Explicit, expiring, signed approval for ONE fresh local engineering snapshot.
 * Does not authorize domain knowledge, production graph writes or autonomous execution. */
public final class PublicationApproval {
    private static final String SCHEMA="UKG03-LOCAL-APPROVAL/1";
    private static final int LIMIT=4096;
    private PublicationApproval(){}
    private static byte[] read(Path path)throws IOException{
        if(!Files.isRegularFile(path))throw new IOException("NOT_FILE");
        try(var in=Files.newInputStream(path)){
            byte[] raw=in.readNBytes(LIMIT+1);
            if(raw.length>LIMIT)throw new IOException("APPROVAL_LIMIT");
            return raw;
        }
    }
    private static String ascii(byte[] raw){
        String s=new String(raw,StandardCharsets.US_ASCII);
        if(!Arrays.equals(s.getBytes(StandardCharsets.US_ASCII),raw))throw new IllegalArgumentException("ENCODING");
        return s;
    }
    private static String[] fields(String statement,Instant now){
        if(!statement.endsWith("\n")||statement.indexOf('\n')!=statement.length()-1)throw new IllegalArgumentException("STATEMENT");
        String[] f=statement.substring(0,statement.length()-1).split("\t",-1);
        if(f.length!=10||!SCHEMA.equals(f[0])||!f[1].matches("[0-9a-f]{40,64}"))throw new IllegalArgumentException("SCHEMA");
        for(int i=2;i<=7;i++)if(!f[i].matches("[0-9a-f]{64}"))throw new IllegalArgumentException("HASH");
        if(f[5].equals(f[6]))throw new IllegalArgumentException("INDEPENDENT_RESTART_REQUIRED");
        Instant issued=Instant.ofEpochSecond(Long.parseLong(f[8])),expires=Instant.ofEpochSecond(Long.parseLong(f[9]));
        if(issued.isAfter(now)||!expires.isAfter(now)||!expires.isAfter(issued)||expires.isAfter(issued.plus(Duration.ofDays(7))))
            throw new IllegalArgumentException("APPROVAL_TIME");
        return f;
    }
    static boolean matches(String approval,String key,String revision,String snapshot,String hash,String schemaHash,Instant now){
        if(approval.isBlank()||key.isBlank())return false;
        try{
            String signed=ascii(read(Path.of(approval)));
            int end=signed.indexOf('\n');
            if(end<0||!signed.endsWith("\n")||signed.indexOf('\n',end+1)!=signed.length()-1)return false;
            String statement=signed.substring(0,end+1);String[] f=fields(statement,now);
            if(!f[1].equals(revision)||!f[2].equals(snapshot)||!f[3].equals(hash)||!f[4].equals(schemaHash))return false;
            var publicKey=KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(read(Path.of(key))));
            var verifier=Signature.getInstance("Ed25519");verifier.initVerify(publicKey);
            verifier.update(statement.getBytes(StandardCharsets.US_ASCII));
            return verifier.verify(Base64.getDecoder().decode(signed.substring(end+1,signed.length()-1)));
        }catch(IOException|GeneralSecurityException|RuntimeException e){return false;}
    }
    // Offline administration, NEVER called by the running service.
    public static void main(String[] args)throws Exception{
        if(args.length==3&&args[0].equals("keygen")){
            Path secret=Path.of(args[1]),pub=Path.of(args[2]);
            if(Files.exists(secret)||Files.exists(pub))throw new IOException("KEY_EXISTS");
            var pair=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            // The operator must choose an ACL-protected private directory.
            if(Files.getFileStore(secret.toAbsolutePath().getParent()).supportsFileAttributeView("posix")){
                Files.createFile(secret,java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
                Files.write(secret,pair.getPrivate().getEncoded(),StandardOpenOption.WRITE);
            }else Files.write(secret,pair.getPrivate().getEncoded(),StandardOpenOption.CREATE_NEW);
            Files.write(pub,pair.getPublic().getEncoded(),StandardOpenOption.CREATE_NEW);
            System.out.println("LOCAL_APPROVAL_KEY_CREATED");return;
        }
        if(args.length==5&&args[0].equals("sign")&&args[4].equals("--confirm-reviewed-local-only")){
            byte[] statement=read(Path.of(args[2]));fields(ascii(statement),Instant.now());
            var privateKey=KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(read(Path.of(args[1]))));
            var signer=Signature.getInstance("Ed25519");signer.initSign(privateKey);signer.update(statement);
            String signed=ascii(statement)+Base64.getEncoder().encodeToString(signer.sign())+"\n";
            Files.writeString(Path.of(args[3]),signed,StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);
            System.out.println("LOCAL_APPROVAL_SIGNED");return;
        }
        throw new IllegalArgumentException("keygen PRIVATE PUBLIC | sign PRIVATE STATEMENT APPROVAL --confirm-reviewed-local-only");
    }
}

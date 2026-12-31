package com.sakhtyar.ukg.auto;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** A bounded, canonical, artifact-bound digest-only source graph. */
public final class BuildManifest {
    public static final String SCHEMA="UKG03-AUTO02-MANIFEST/1";
    public static final String EVIDENCE_SCHEMA="UKG03-AUTO03-MANIFEST/2";
    public static final int MAX_BYTES=100_000_000;
    private BuildManifest(){}
    public record Loaded(Snapshot snapshot,String buildId,String sourceHash,boolean evidenceSchema){}
    public static Loaded read(InputStream stream,String expectedRevision,String expectedBuildId,String expectedHash) throws IOException {
        token(expectedHash);token(expectedBuildId);
        byte[] raw=stream.readNBytes(MAX_BYTES+1);
        if(raw.length>MAX_BYTES||!byteHash(raw).equals(expectedHash))throw new IOException("MANIFEST_HASH_OR_LIMIT");
        String text=new String(raw,StandardCharsets.US_ASCII);
        if(!Arrays.equals(text.getBytes(StandardCharsets.US_ASCII),raw)||!text.endsWith("\n"))throw new IOException("MANIFEST_ENCODING");
        try(BufferedReader br=new BufferedReader(new StringReader(text))){
            String[] header=br.readLine().split("\t",-1);
            if(header.length!=5||!(SCHEMA.equals(header[0])||EVIDENCE_SCHEMA.equals(header[0]))||!header[1].equals(expectedRevision)||!header[2].equals(expectedBuildId)||!"COMPLETE_DRAFT".equals(header[4]))throw new IOException("MANIFEST_PROVENANCE");
            token(header[3]);boolean evidenceSchema=EVIDENCE_SCHEMA.equals(header[0]);
            Map<String,Fact> fs=new HashMap<>();Map<String,Edge> es=new HashMap<>();
            String previous="",line;
            while((line=br.readLine())!=null){
                if(line.length()>2048||line.compareTo(previous)<=0||(long)fs.size()+es.size()>=LIMIT)throw new IOException("MANIFEST_ORDER_OR_LIMIT");
                previous=line;String[] v=line.split("\t",-1);
                if((v.length==6||(evidenceSchema&&v.length==11))&&v[0].equals("F")){
                    var f=new Fact(v[1],v[2],v[3],v[4],v[5],v.length==11?
                            new Evidence(v[6],v[7],Integer.parseInt(v[8]),Integer.parseInt(v[9]),v[10]):null);
                    if(fs.putIfAbsent(f.id(),f)!=null)throw new IOException("DUPLICATE_FACT");
                }else if((v.length==5||(evidenceSchema&&v.length==6))&&v[0].equals("E")){
                    var e=new Edge(v[1],v[2],v[3],v[4],v.length==6?List.of(v[5].split(",",-1)):List.of());if(es.putIfAbsent(e.id(),e)!=null)throw new IOException("DUPLICATE_EDGE");
                }else throw new IOException("MANIFEST_ROW");
            }
            if(fs.isEmpty()||es.isEmpty())throw new IOException("EMPTY_MANIFEST");
            return new Loaded(Snapshot.of(header[1],fs,es),header[2],header[3],evidenceSchema);
        }catch(IllegalArgumentException ex){throw new IOException("MANIFEST_EVIDENCE",ex);}
    }
}

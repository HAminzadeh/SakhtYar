package com.sakhtyar.knowledge.ukg;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Independent domain contract; no runtime registration or database side effects. */
public final class GraphCore {
    private GraphCore() {}
    public enum Scope { REAL, TEST, DEV }
    public enum Kind { RULE, CONCEPT, DOCUMENT, SYMBOL, COMMUNITY }
    public enum Relation { CONSTRAINS, REFERENCES, DEPENDS_ON, MEMBER_OF }
    public enum State { DRAFT, PROPOSED, REVIEWED, APPROVED, PUBLISHED, DEPRECATED, CONFLICT }
    public enum Error { INVALID, INCOMPATIBLE, ORPHAN, DUPLICATE, STALE, DENIED }
    public static final class Rejected extends IllegalArgumentException {
        public final Error code;
        public Rejected(Error code) { super(code.name()); this.code=code; }
    }
    static void require(boolean ok, Error error) { if (!ok) throw new Rejected(error); }
    static String token(String s) { require(s!=null && !s.isBlank() && s.length()<=512 && s.chars().noneMatch(Character::isISOControl),Error.INVALID); return s; }
    static String digest(String s) { require(s!=null && s.matches("[0-9a-f]{64}"),Error.INVALID); return s; }
    public static String hash(String... fields) {
        try { var md=MessageDigest.getInstance("SHA-256"); for(String f:fields){ byte[] b=Objects.requireNonNull(f).getBytes(StandardCharsets.UTF_8); md.update(java.nio.ByteBuffer.allocate(4).putInt(b.length).array()); md.update(b); } return HexFormat.of().formatHex(md.digest()); }
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public record Namespace(UUID owner, UUID caseId, Scope scope) { public Namespace { Objects.requireNonNull(owner); Objects.requireNonNull(caseId); Objects.requireNonNull(scope); } }
    public record Version(Namespace namespace, UUID id, int schema, String sourceRevision) { public Version { Objects.requireNonNull(namespace); Objects.requireNonNull(id); Schema.requireReadable(schema); token(sourceRevision); } }
    public static final class Schema {
        public static final int CURRENT=2;
        public static void requireReadable(int version){require(version==1||version==CURRENT,Error.INCOMPATIBLE);}
        public static void requireWritable(int version){require(version==CURRENT,Error.INCOMPATIBLE);}
    }
    public record Evidence(String sourceRef, String revision, String sha256, int firstLine, int lastLine, String extractor, String extractorVersion, double confidence, Instant validFrom, Instant validUntil) {
        public Evidence { token(sourceRef); token(revision); digest(sha256); token(extractor); token(extractorVersion); require(firstLine>=0&&lastLine>=firstLine&&Double.isFinite(confidence)&&confidence>=0&&confidence<=1,Error.INVALID); Objects.requireNonNull(validFrom); require(validUntil==null||validUntil.isAfter(validFrom),Error.INVALID); }
        public boolean fresh(Instant at,String currentRevision){return revision.equals(currentRevision)&&!at.isBefore(validFrom)&&(validUntil==null||at.isBefore(validUntil));}
        String fingerprint(){return hash(sourceRef,revision,sha256,Integer.toString(firstLine),Integer.toString(lastLine),extractor,extractorVersion,Double.toString(confidence),validFrom.toString(),Objects.toString(validUntil,""));}
    }
    public static String stableKey(Namespace ns,String domain,String repository,String ref,String identity){return hash(ns.owner().toString(),ns.caseId().toString(),ns.scope().name(),token(domain),token(repository),token(ref),token(identity));}
    public sealed interface Property permits Text, Number, Flag { String canonical(); }
    public record Text(String value) implements Property { public Text {token(value);} public String canonical(){return "s:"+value;} }
    public record Number(long value) implements Property { public String canonical(){return "n:"+value;} }
    public record Flag(boolean value) implements Property { public String canonical(){return "b:"+value;} }
    public record Node(Version version,String key,Kind kind,UUID legacyId,Map<String,Property> properties,Evidence evidence,boolean tombstone) {
        public Node { Objects.requireNonNull(version); digest(key); Objects.requireNonNull(kind); Objects.requireNonNull(evidence); require(properties!=null&&properties.size()<=32,Error.INVALID); properties.forEach((k,v)->{require(k!=null&&k.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}")&&v!=null,Error.INVALID);}); properties=Map.copyOf(properties); }
        String fingerprint(){var fields=new ArrayList<String>(List.of(key,kind.name(),Objects.toString(legacyId,""),evidence.fingerprint(),Boolean.toString(tombstone)));new TreeMap<>(properties).forEach((k,v)->{fields.add(k);fields.add(v.canonical());});return hash(fields.toArray(String[]::new));}
    }
    public record Edge(Version version,String from,Relation relation,String to,Evidence evidence) {
        public Edge {Objects.requireNonNull(version);digest(from);digest(to);Objects.requireNonNull(relation);Objects.requireNonNull(evidence);require(!from.equals(to),Error.INVALID);}
        public String key(){return hash(from,relation.name(),to);}
        String fingerprint(){return hash(key(),evidence.fingerprint());}
    }
    public record Receipt(Version version,String contentHash,int nodes,int edges) {}
    public static Receipt validate(Version v,List<Node> nodes,List<Edge> edges,Instant at){
        Schema.requireWritable(v.schema()); require(nodes.size()<=10000&&edges.size()<=50000,Error.INVALID);
        var byKey=new TreeMap<String,Node>();var fingerprints=new TreeMap<String,String>();
        for(Node n:nodes){require(v.equals(n.version()),Error.INVALID);require(byKey.putIfAbsent(n.key(),n)==null,Error.DUPLICATE);require(n.evidence().fresh(at,v.sourceRevision()),Error.STALE);fingerprints.put("N"+n.key(),n.fingerprint());}
        for(Edge e:edges){require(v.equals(e.version()),Error.INVALID);Node a=byKey.get(e.from()),b=byKey.get(e.to());require(a!=null&&b!=null&&!a.tombstone()&&!b.tombstone(),Error.ORPHAN);require(e.relation()!=Relation.CONSTRAINS||(a.kind()==Kind.RULE&&b.kind()==Kind.CONCEPT),Error.INVALID);require(e.evidence().fresh(at,v.sourceRevision()),Error.STALE);require(fingerprints.putIfAbsent("E"+e.key(),e.fingerprint())==null,Error.DUPLICATE);}
        var fields=new ArrayList<String>(List.of(v.namespace().owner().toString(),v.namespace().caseId().toString(),v.namespace().scope().name(),v.id().toString(),Integer.toString(v.schema()),v.sourceRevision()));fingerprints.forEach((k,f)->{fields.add(k);fields.add(f);});return new Receipt(v,hash(fields.toArray(String[]::new)),nodes.size(),edges.size());
    }
    public record Approval(UUID reviewer,String contentHash){public Approval{Objects.requireNonNull(reviewer);digest(contentHash);}}
    /** Pure transition validation; caller must enforce authority and persist audit atomically. */
    public static State transition(State from,State to,Receipt receipt,Approval approval){
        boolean allowed=switch(from){case DRAFT->to==State.PROPOSED;case PROPOSED->to==State.REVIEWED||to==State.CONFLICT;case REVIEWED->to==State.APPROVED||to==State.CONFLICT;case APPROVED->to==State.PUBLISHED||to==State.CONFLICT;case PUBLISHED->to==State.DEPRECATED;case CONFLICT->to==State.DRAFT;case DEPRECATED->false;};require(allowed,Error.INVALID);if(to==State.APPROVED||to==State.PUBLISHED){require(approval!=null&&receipt!=null&&approval.contentHash().equals(receipt.contentHash()),Error.STALE);}return to;
    }
}

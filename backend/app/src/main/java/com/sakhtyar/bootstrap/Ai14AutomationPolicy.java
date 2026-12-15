package com.sakhtyar.bootstrap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.text.Normalizer;
import java.util.*;

/** Fixed, versioned product triggers. No model, expressions, executable strings or mutable definitions. */
public final class Ai14AutomationPolicy {
    private Ai14AutomationPolicy() {}
    public static final String PREFIX = "sakhtyar.ai14.v1.";
    public static final String VERSION = "1";
    public static final int RUNS_PER_MINUTE = 10;
    public static final int HISTORY_LIMIT = 20;
    public static final int TIMEOUT_SECONDS = 20;
    public enum Definition { DOCUMENT_REVIEW, MARKET_FRESHNESS }
    public enum Freshness { FRESH, STALE, NO_DATA, INVALID }
    public record Target(Definition definition, UUID documentId, String city, Integer periodDays) {}
    public record Trigger(UUID eventId, Target target) {}
    public record SchedulePreview(String timezone, LocalDateTime localTime, String status, Instant instant) {}
    public record ScheduleRequest(String timezone, LocalDate date, LocalTime time) {}
    public record Process(String id, String owner, String trigger, String permission, int slaSeconds, String effect, String state) {}
    public static List<Process> catalog() {
        return List.of(
            new Process("CASE_INTAKE", "casefile", "EVENT", "CASE_WRITE", 0, "DRAFT_ONLY", "BLOCKED"),
            new Process("MISSING_DOCUMENTS", "document", "EVENT", "DOCUMENT_READ", 0, "READ_ONLY", "BLOCKED"),
            new Process("DOCUMENT_REVIEW", "document", "MANUAL", "AGENT_USE+CASE_READ+DOCUMENT_READ", 20, "READ_ONLY_GATE", "AVAILABLE_IF_ENABLED"),
            new Process("KNOWLEDGE_REINDEX", "knowledge", "SCHEDULE", "USER_MANAGE", 0, "WRITE_REVIEW_REQUIRED", "BLOCKED"),
            new Process("MARKET_FRESHNESS", "market-intelligence", "MANUAL", "AGENT_USE+CASE_READ", 20, "READ_ONLY_DIAGNOSTIC", "AVAILABLE_IF_ENABLED"),
            new Process("REPORT_DRAFT", "analysis", "MANUAL", "CASE_READ", 0, "DRAFT_ONLY", "BLOCKED"),
            new Process("REGULATION_RISK_ALERT", "monitoring", "EVENT", "CASE_READ", 0, "INTERNAL_ALERT_REVIEW", "BLOCKED"),
            new Process("PROJECT_FOLLOWUP", "casefile", "SCHEDULE", "CASE_READ", 0, "READ_ONLY", "BLOCKED")
        );
    }
    public static Target validate(Target t) {
        if(t==null || t.definition()==null) throw invalid();
        if(t.definition()==Definition.DOCUMENT_REVIEW) {
            if(t.documentId()==null || t.city()!=null || t.periodDays()!=null) throw invalid();
            return t;
        }
        if(t.documentId()!=null || t.city()==null || t.periodDays()==null || t.periodDays()<1 || t.periodDays()>90) throw invalid();
        String city=Normalizer.normalize(t.city().strip(), Normalizer.Form.NFC);
        if(city.isEmpty() || city.length()>120 || city.getBytes(StandardCharsets.UTF_8).length>150 || !city.matches("[\\p{L}\\p{M}][\\p{L}\\p{M} \\u200c-]*")) throw invalid();
        return new Target(t.definition(),null,city,t.periodDays());
    }
    public static Trigger validate(Trigger t) {
        if(t==null || t.eventId()==null || t.eventId().getMostSignificantBits()==0 && t.eventId().getLeastSignificantBits()==0) throw invalid();
        return new Trigger(t.eventId(),validate(t.target()));
    }
    public static String actorPrefix(String actor) {
        if(actor==null || actor.isBlank() || actor.length()>150) throw invalid();
        try {
            return PREFIX+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(actor.getBytes(StandardCharsets.UTF_8)))+".";
        } catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA256_UNAVAILABLE",e);}
    }
    public static String workflowId(String actor, UUID event) {
        if(event==null) throw invalid();
        return actorPrefix(actor)+event;
    }
    public static String artifact(Target input) {
        Target t=validate(input);
        if(t.definition()==Definition.DOCUMENT_REVIEW) return t.documentId().toString();
        return "market."+Base64.getUrlEncoder().withoutPadding().encodeToString(t.city().getBytes(StandardCharsets.UTF_8))+"."+t.periodDays();
    }
    public static Target marketArtifact(String artifact) {
        try {
            if(artifact==null || artifact.length()>300) throw invalid();
            String[] parts=artifact.split("\\.",-1);
            if(parts.length!=3 || !"market".equals(parts[0])) throw invalid();
            String city=new String(Base64.getUrlDecoder().decode(parts[1]),StandardCharsets.UTF_8);
            Target t=validate(new Target(Definition.MARKET_FRESHNESS,null,city,Integer.valueOf(parts[2])));
            if(!artifact(t).equals(artifact)) throw invalid();
            return t;
        }catch(RuntimeException ex){throw invalid();}
    }
    public static String component(Definition d) {
        return switch(Objects.requireNonNull(d)){case DOCUMENT_REVIEW -> "document-review-gate"; case MARKET_FRESHNESS -> "ai14-market-freshness";};
    }
    public static Freshness freshness(long count, Instant latest, Instant now) {
        Objects.requireNonNull(now);
        if(count<0 || count==0 && latest!=null || count>0 && (latest==null || latest.isAfter(now))) return Freshness.INVALID;
        if(count==0) return Freshness.NO_DATA;
        return latest.isBefore(now.minus(Duration.ofHours(24)))?Freshness.STALE:Freshness.FRESH;
    }
    /** A single local-time preview, never a scheduled job. Gap skips; overlap uses the earlier instant. */
    public static SchedulePreview schedule(ScheduleRequest r) {
        if(r==null || r.timezone()==null || r.timezone().length()>80 || !ZoneId.getAvailableZoneIds().contains(r.timezone()) || r.date()==null || r.time()==null || r.date().getYear()<2000 || r.date().getYear()>2100 || r.time().getSecond()!=0 || r.time().getNano()!=0) throw invalid();
        ZoneId zone=ZoneId.of(r.timezone()); LocalDateTime local=LocalDateTime.of(r.date(),r.time());
        var offsets=zone.getRules().getValidOffsets(local);
        if(offsets.isEmpty()) return new SchedulePreview(zone.getId(),local,"DST_GAP_SKIPPED",null);
        Instant instant=offsets.stream().map(local::toInstant).min(Comparator.naturalOrder()).orElseThrow();
        return new SchedulePreview(zone.getId(),local,offsets.size()>1?"DST_OVERLAP_EARLIER":"VALID",instant);
    }
    public static IllegalArgumentException invalid(){return new IllegalArgumentException("AUTOMATION_INPUT_INVALID");}
}

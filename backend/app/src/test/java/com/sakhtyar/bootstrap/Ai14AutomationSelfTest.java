package com.sakhtyar.bootstrap;

import static com.sakhtyar.bootstrap.Ai14AutomationPolicy.*;
import java.time.*;
import java.util.*;

/** No Spring, DB, provider, external dispatch or real case. */
public final class Ai14AutomationSelfTest {
    private static int passed;
    private static void ok(String label, boolean condition){if(!condition)throw new AssertionError(label);passed++;System.out.println("[PASS] "+label);}
    private static void rejects(String label,Runnable operation){try{operation.run();throw new AssertionError(label);}catch(IllegalArgumentException ex){ok(label,true);}}
    public static void main(String[] args){
        passed=0;
        UUID doc=UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID event=UUID.fromString("00000000-0000-4000-8000-000000000002");
        var d=new Target(Definition.DOCUMENT_REVIEW,doc,null,null);
        var m=new Target(Definition.MARKET_FRESHNESS,null,"تهران",30);
        ok("eight catalog processes",catalog().size()==8);
        ok("only two executable definitions",catalog().stream().filter(x->x.state().equals("AVAILABLE_IF_ENABLED")).count()==2);
        ok("no externally executable effect",catalog().stream().filter(x->x.state().equals("AVAILABLE_IF_ENABLED")).allMatch(x->x.effect().startsWith("READ_ONLY")));
        ok("document artifact canonical",artifact(d).equals(doc.toString()));
        ok("market artifact round trip",marketArtifact(artifact(m)).equals(m));
        ok("market canonical whitespace",validate(new Target(Definition.MARKET_FRESHNESS,null,"  تهران  ",30)).equals(m));
        ok("unicode normalization",artifact(new Target(Definition.MARKET_FRESHNESS,null,"Cafe\u0301",1)).equals(artifact(new Target(Definition.MARKET_FRESHNESS,null,"Café",1))));
        ok("persian ZWNJ accepted",validate(new Target(Definition.MARKET_FRESHNESS,null,"علی\u200cآباد",30)).city().contains("\u200c"));
        ok("minimum period",validate(new Target(Definition.MARKET_FRESHNESS,null,"Tehran",1)).periodDays()==1);
        ok("maximum period",validate(new Target(Definition.MARKET_FRESHNESS,null,"Tehran",90)).periodDays()==90);
        rejects("no arbitrary definition",()->validate(new Target(null,null,null,null)));
        rejects("null target",()->validate((Target)null));
        rejects("missing document",()->validate(new Target(Definition.DOCUMENT_REVIEW,null,null,null)));
        rejects("mixed document market",()->validate(new Target(Definition.DOCUMENT_REVIEW,doc,"Tehran",30)));
        rejects("market document injection",()->validate(new Target(Definition.MARKET_FRESHNESS,doc,"Tehran",30)));
        rejects("no city",()->validate(new Target(Definition.MARKET_FRESHNESS,null,null,30)));
        rejects("empty city",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"  ",30)));
        rejects("no period",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"Tehran",null)));
        rejects("period zero",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"Tehran",0)));
        rejects("period too long",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"Tehran",91)));
        rejects("SQL text rejected",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"a';drop table t",30)));
        rejects("shell text rejected",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"a|ls",30)));
        rejects("control char rejected",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"a\nb",30)));
        rejects("byte limit",()->validate(new Target(Definition.MARKET_FRESHNESS,null,"ش".repeat(76),30)));
        rejects("invalid artifact",()->marketArtifact("market.***.30"));
        rejects("noncanonical artifact",()->marketArtifact(artifact(m).replace(".30",".030")));
        rejects("document as market artifact",()->marketArtifact(doc.toString()));
        rejects("null event",()->validate(new Trigger(null,m)));
        rejects("zero event",()->validate(new Trigger(new UUID(0,0),m)));
        ok("event stable",workflowId("synthetic-one",event).equals(workflowId("synthetic-one",event)));
        ok("different actors isolated",!workflowId("synthetic-one",event).equals(workflowId("synthetic-two",event)));
        ok("different events isolated",!workflowId("synthetic-one",event).equals(workflowId("synthetic-one",doc)));
        ok("actor not included raw",!workflowId("synthetic-one",event).contains("synthetic-one"));
        ok("workflow ID bounded",workflowId("synthetic-one",event).length()<=160);
        ok("actor prefix no LIKE wildcards",!actorPrefix("a%_b").contains("%")&&!actorPrefix("a%_b").contains("_"));
        rejects("empty actor",()->actorPrefix(" "));
        ok("exact document gate reuse",component(d.definition()).equals("document-review-gate"));
        ok("fixed market component",component(m.definition()).equals("ai14-market-freshness"));
        Instant now=Instant.parse("2026-12-15T00:00:00Z");
        ok("no market data",freshness(0,null,now)==Freshness.NO_DATA);
        ok("fresh market",freshness(1,now,now)==Freshness.FRESH);
        ok("24h boundary inclusive",freshness(2,now.minusSeconds(86400),now)==Freshness.FRESH);
        ok("older than 24h stale",freshness(2,now.minusSeconds(86401),now)==Freshness.STALE);
        ok("future data invalid",freshness(1,now.plusSeconds(1),now)==Freshness.INVALID);
        ok("missing timestamp invalid",freshness(1,null,now)==Freshness.INVALID);
        ok("zero with timestamp invalid",freshness(0,now,now)==Freshness.INVALID);
        ok("negative count invalid",freshness(-1,null,now)==Freshness.INVALID);
        var gap=schedule(new ScheduleRequest("Europe/Berlin",LocalDate.of(2026,3,29),LocalTime.of(2,30)));
        ok("DST gap skipped",gap.status().equals("DST_GAP_SKIPPED")&&gap.instant()==null);
        var fold=schedule(new ScheduleRequest("Europe/Berlin",LocalDate.of(2026,10,25),LocalTime.of(2,30)));
        ok("DST overlap earlier instant",fold.status().equals("DST_OVERLAP_EARLIER")&&fold.instant().equals(Instant.parse("2026-10-25T00:30:00Z")));
        var iran=schedule(new ScheduleRequest("Asia/Tehran",LocalDate.of(2026,12,15),LocalTime.of(9,0)));
        ok("Tehran schedule preview",iran.status().equals("VALID")&&iran.instant().equals(Instant.parse("2026-12-15T05:30:00Z")));
        rejects("unknown timezone",()->schedule(new ScheduleRequest("Mars/Olympus",LocalDate.of(2026,12,15),LocalTime.NOON)));
        rejects("offset not IANA zone",()->schedule(new ScheduleRequest("+03:30",LocalDate.of(2026,12,15),LocalTime.NOON)));
        rejects("no second granularity",()->schedule(new ScheduleRequest("Asia/Tehran",LocalDate.of(2026,12,15),LocalTime.of(9,0,1))));
        rejects("date bound",()->schedule(new ScheduleRequest("Asia/Tehran",LocalDate.of(2200,12,15),LocalTime.NOON)));
        System.out.println("AI-14 standalone: "+passed+" passed, 0 failed, 0 skipped");
    }
}

package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class Ai10CopilotSelfTest {
    private static int passed;
    private static final UUID CASE=UUID.randomUUID();
    private static final Set<String> PERMS=Set.of("AGENT_USE","CASE_READ","PROPERTY_READ");
    private static final CopilotRuns.Owner OWNER=new CopilotRuns.Owner("synthetic-owner",PERMS,Scope.CASE,CASE);
    private static class MutableClock extends Clock {
        Instant now=Instant.parse("2026-01-01T00:00:00Z"); public ZoneId getZone(){return ZoneOffset.UTC;} public Clock withZone(ZoneId zone){return this;} public Instant instant(){return now;}
    }
    private static Request request(){return new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.CASE,CASE,Topic.PROPERTY,"برای مشارکت در ساخت چه اطلاعاتی لازم است؟");}
    private static Answer answer(){return CopilotAnswers.fromTool(Topic.PROPERTY,"SUCCESS",Map.of("landAreaM2",new BigDecimal("125.50")),List.of(),"PropertyService.get","1.0",UUID.randomUUID());}
    private static void check(String name,boolean result){if(!result)throw new AssertionError(name);passed++;System.out.println("[PASS] "+name);}
    private static boolean rejects(Class<? extends Throwable> type,Runnable r){try{r.run();return false;}catch(Throwable e){return type.isInstance(e);}}
    public static void main(String[] args)throws Exception{run();}
    public static void run()throws Exception{
        passed=0;
        check("scope mismatch",rejects(IllegalArgumentException.class,()->new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.GENERAL,CASE,Topic.GUIDE,"سوال")));
        check("topic mismatch",rejects(IllegalArgumentException.class,()->new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.CASE,CASE,Topic.CONFIG,"سوال")));
        check("empty input",rejects(IllegalArgumentException.class,()->new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.CASE,CASE,Topic.PROPERTY,"  ")));
        check("input length",rejects(IllegalArgumentException.class,()->new Request(UUID.randomUUID(),UUID.randomUUID(),Scope.CASE,CASE,Topic.PROPERTY,"x".repeat(1001))));
        check("request redaction",!request().toString().contains("مشارکت"));
        check("general permission links",CopilotAnswers.general(Topic.GUIDE,Set.of("AGENT_USE")).links().stream().noneMatch(l->l.path().equals("/cases")));
        check("no source",CopilotAnswers.general(Topic.KNOWLEDGE,PERMS).status()==Status.NO_SOURCE);
        check("market unavailable",CopilotAnswers.general(Topic.MARKET,PERMS).status()==Status.UNAVAILABLE);
        check("admin metrics without probe",CopilotAnswers.admin(Topic.HEALTH,false,false,Set.of("OPERATIONS_READ"),UUID.randomUUID()).facts().size()==4);
        check("admin links scoped",CopilotAnswers.admin(Topic.CONFIG,false,false,Set.of("OPERATIONS_READ"),UUID.randomUUID()).links().stream().noneMatch(l->l.path().equals("/admin/config")));
        var a=answer();check("property missing fields and exact decimal",a.status()==Status.PARTIAL&&a.facts().getFirst().value().equals("125.50")&&a.missingFields().size()==2);
        check("non-executable draft",a.draft()!=null&&!a.draft().executable()&&rejects(IllegalArgumentException.class,()->new Draft("write",List.of(),true)));
        check("no fake evidence on missing source",CopilotAnswers.fromTool(Topic.FINANCE,"NEEDS_INPUT",Map.of(),List.of(),"Finance","1",UUID.randomUUID()).evidence().isEmpty());
        check("money requires currency",CopilotAnswers.fromTool(Topic.FINANCE,"SUCCESS",Map.of("projectedProfit",BigDecimal.ONE),List.of(),"Finance","1",UUID.randomUUID()).facts().isEmpty());
        check("money exact currency",CopilotAnswers.fromTool(Topic.FINANCE,"SUCCESS",Map.of("projectedProfit",new BigDecimal("123.45"),"currencyCode","IRR"),List.of(),"Finance","1",UUID.randomUUID()).facts().getFirst().unit().equals("IRR"));
        check("untrusted free text rejected",CopilotAnswers.fromTool(Topic.SUMMARY,"SUCCESS",Map.of("status","<script>alert(1)</script>"),List.of(),"CaseService.get","1",UUID.randomUUID()).facts().isEmpty());
        MutableClock clock=new MutableClock();var runs=new CopilotRuns(clock);Request req=request();Ticket t=runs.create(OWNER,req,"digest");
        check("idempotent ticket",runs.create(OWNER,req,"digest").equals(t));
        check("idempotency conflict",rejects(IllegalArgumentException.class,()->runs.create(OWNER,req,"different")));
        var alien=new CopilotRuns.Owner("synthetic-other",PERMS,Scope.CASE,CASE);
        check("cross actor replay",rejects(SecurityException.class,()->runs.events(alien,t.runId(),0)));
        check("cross case replay",rejects(SecurityException.class,()->runs.events(new CopilotRuns.Owner(OWNER.actor(),PERMS,Scope.CASE,UUID.randomUUID()),t.runId(),0)));
        check("permission drift",rejects(SecurityException.class,()->runs.events(new CopilotRuns.Owner(OWNER.actor(),Set.of("AGENT_USE","CASE_READ"),Scope.CASE,CASE),t.runId(),0)));
        check("initial status only",runs.events(OWNER,t.runId(),0).events().size()==1);
        AtomicInteger work=new AtomicInteger();runs.execute(OWNER,t.runId(),req,"digest",()->{},()->{work.incrementAndGet();return answer();});runs.execute(OWNER,t.runId(),req,"digest",()->{},()->{work.incrementAndGet();return answer();});
        check("execute once and replay cursor",work.get()==1&&runs.events(OWNER,t.runId(),2).events().getFirst().type().equals("answer")&&runs.events(OWNER,t.runId(),4).events().isEmpty());
        check("invalid cursor",rejects(IllegalArgumentException.class,()->runs.events(OWNER,t.runId(),5)));
        runs.clear(OWNER,t.runId());check("clear removes replay",rejects(SecurityException.class,()->runs.events(OWNER,t.runId(),0)));
        Request r2=request();Ticket t2=runs.create(OWNER,r2,"d2");var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var pool=Executors.newSingleThreadExecutor()){
            var future=pool.submit(()->runs.execute(OWNER,t2.runId(),r2,"d2",()->{},()->{started.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException ex){Thread.currentThread().interrupt();}return answer();}));
            if(!started.await(2,TimeUnit.SECONDS))throw new AssertionError("worker start");
            runs.cancel(OWNER,t2.runId());release.countDown();future.get(3,TimeUnit.SECONDS);
        }
        check("cancel while running suppresses answer",runs.events(OWNER,t2.runId(),0).events().stream().noneMatch(e->e.answer()!=null)&&runs.events(OWNER,t2.runId(),0).terminal());
        Request r3=request();Ticket t3=runs.create(OWNER,r3,"d3");AtomicInteger guard=new AtomicInteger();check("revocation before release",rejects(SecurityException.class,()->runs.execute(OWNER,t3.runId(),r3,"d3",()->{if(guard.incrementAndGet()>1)throw new SecurityException();},Ai10CopilotSelfTest::answer))&&rejects(SecurityException.class,()->runs.events(OWNER,t3.runId(),0)));
        Request r4=request();Ticket t4=runs.create(OWNER,r4,"d4");runs.execute(OWNER,t4.runId(),r4,"d4",()->{},()->{throw new IllegalStateException("SECRET_RAW_TEXT");});check("failure redaction",!runs.events(OWNER,t4.runId(),0).toString().contains("SECRET_RAW_TEXT"));
        clock.now=clock.now.plus(Duration.ofMinutes(5));check("expiry",rejects(SecurityException.class,()->runs.events(OWNER,t4.runId(),0)));
        for(int i=0;i<8;i++){var r=request();runs.create(OWNER,r,"d"+i);}check("per actor capacity",rejects(IllegalStateException.class,()->runs.create(OWNER,request(),"overflow")));
        System.out.println("AI10_JAVA_RESULT passed="+passed);
    }
}

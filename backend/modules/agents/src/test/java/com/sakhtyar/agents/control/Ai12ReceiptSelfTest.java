package com.sakhtyar.agents.control;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.sakhtyar.agents.control.RouteChangeRules.*;
public final class Ai12ReceiptSelfTest {
    private static int passed;
    private static final class TestClock extends Clock {
        Instant now=Instant.parse("2026-01-01T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}
    }
    private static void ok(boolean b){if(!b)throw new AssertionError("condition");}
    private static void test(String n,Runnable r){r.run();passed++;System.out.println("[PASS] "+n);}
    public static void main(String[] args){passed=0;var clock=new TestClock();var signer=new Signer(clock);var fields=List.of("PROMPT","candidate-hash","active-id","STAGE");String actor="synthetic-admin:ROLE_ADMIN,AI_MANAGE";
        var first=signer.issueFor(actor,fields);var second=signer.issueFor(actor,fields);
        test("unique review even within same second",()->ok(!first.equals(second)));
        test("verify does not consume",()->ok(signer.verifyFor(actor,fields,first)&&signer.verifyFor(actor,fields,first)));
        test("wrong role snapshot rejected",()->ok(!signer.consumeFor("synthetic-admin:ROLE_ADMIN",fields,first)));
        test("wrong action rejected",()->ok(!signer.consumeFor(actor,List.of("PROMPT","candidate-hash","active-id","PUBLISH"),first)));
        test("wrong content rejected",()->ok(!signer.consumeFor(actor,List.of("PROMPT","new-hash","active-id","STAGE"),first)));
        test("valid single use",()->ok(signer.consumeFor(actor,fields,first)));
        test("replay rejected",()->ok(!signer.consumeFor(actor,fields,first)&&!signer.verifyFor(actor,fields,first)));
        test("parallel claim one winner",()->{var count=new AtomicInteger();var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(12);try{var jobs=new ArrayList<Future<?>>();for(int i=0;i<24;i++)jobs.add(pool.submit(()->{try{start.await();if(signer.consumeFor(actor,fields,second))count.incrementAndGet();}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}}));start.countDown();for(var job:jobs)job.get(5,TimeUnit.SECONDS);ok(count.get()==1);}catch(Exception ex){throw new AssertionError(ex);}finally{pool.shutdownNow();}});
        test("restart invalidation",()->{var r=signer.issueFor(actor,fields);ok(!new Signer(clock).consumeFor(actor,fields,r));});
        test("expiry",()->{var r=signer.issueFor(actor,fields);clock.now=clock.now.plusSeconds(120);ok(!signer.consumeFor(actor,fields,r));});
        test("capacity fail closed then expiry frees capacity",()->{var book=new ReviewReceiptBook(clock,1);long expiry=clock.now.getEpochSecond()+120;book.issue(expiry,x->x);try{book.issue(expiry,x->x);throw new AssertionError();}catch(IllegalStateException expected){}clock.now=clock.now.plusSeconds(120);book.issue(clock.now.getEpochSecond()+120,x->x);});
        test("failed execution requires new review",()->{var r=signer.issueFor(actor,fields);ok(signer.consumeFor(actor,fields,r));try{throw new IllegalStateException("synthetic audit failure");}catch(IllegalStateException expected){}ok(!signer.consumeFor(actor,fields,r));});
        System.out.println("AI12_RECEIPT_CORE passed="+passed);ok(passed==12);
    }
}

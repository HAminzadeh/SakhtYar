package com.sakhtyar.knowledge.ukg;
import java.time.Instant;
import java.util.*;
import static com.sakhtyar.knowledge.ukg.GraphCore.*;
import static com.sakhtyar.knowledge.ukg.GraphSnapshots.*;
public class GraphSnapshotsSmoke {
 static int checks;
 static void check(boolean b){if(!b)throw new AssertionError();checks++;}
 static void reject(Runnable r){try{r.run();throw new AssertionError();}catch(Rejected e){checks++;}}
 public static void main(String[] args) throws Exception {
  var now=Instant.parse("2026-01-01T00:00:00Z"); var ns=new Namespace(UUID.randomUUID(),UUID.randomUUID(),Scope.TEST);
  var other=new Namespace(ns.owner(),ns.caseId(),Scope.REAL); var repo=new ReferenceRepository();
  var a=Snapshot.checked(new Version(ns,UUID.randomUUID(),2,"a"),List.of(),List.of(),now);
  var b=Snapshot.checked(new Version(ns,UUID.randomUUID(),2,"b"),List.of(),List.of(),now);
  var c=Snapshot.checked(new Version(ns,UUID.randomUUID(),2,"c"),List.of(),List.of(),now);
  var reviewer=UUID.randomUUID(); var aa=new Approval(reviewer,a.receipt().contentHash());var ab=new Approval(reviewer,b.receipt().contentHash());var ac=new Approval(reviewer,c.receipt().contentHash());
  repo.stage(a,now);repo.stage(a,now);check(repo.current(ns).isEmpty());repo.promote(ns,a.version().id(),null,aa,now);check(repo.current(ns).orElseThrow().equals(a));
  repo.stage(b,now);repo.stage(c,now);check(repo.current(ns).orElseThrow().equals(a));check(repo.current(other).isEmpty());
  reject(()->repo.promote(other,b.version().id(),null,ab,now));reject(()->repo.promote(ns,b.version().id(),a.version().id(),aa,now));reject(()->repo.rollback(ns,b.version().id(),a.version().id(),ab,now));
  var start=new java.util.concurrent.CountDownLatch(1);var wins=new java.util.concurrent.atomic.AtomicInteger();var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
  try {var jobs=new ArrayList<java.util.concurrent.Future<?>>();for(var s:List.of(b,c)){jobs.add(pool.submit(()->{try{start.await();repo.promote(ns,s.version().id(),a.version().id(),s==b?ab:ac,now);wins.incrementAndGet();}catch(Rejected expected){}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new RuntimeException(ex);}}));}start.countDown();for(var j:jobs)j.get();}finally{pool.shutdownNow();}
  check(wins.get()==1);var winner=repo.current(ns).orElseThrow();check(winner.equals(b)||winner.equals(c));repo.promote(ns,winner.version().id(),a.version().id(),winner.equals(b)?ab:ac,now);check(repo.current(ns).orElseThrow().equals(winner));repo.rollback(ns,a.version().id(),winner.version().id(),aa,now);check(repo.current(ns).orElseThrow().equals(a));
  reject(()->repo.stage(new Snapshot(a.version(),List.of(),List.of(),b.receipt()),now));check(repo.current(ns).orElseThrow().equals(a));
  System.out.println("SNAPSHOT PASS checks="+checks);
 }
}

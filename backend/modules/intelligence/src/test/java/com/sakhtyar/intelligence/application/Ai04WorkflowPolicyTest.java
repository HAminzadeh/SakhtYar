package com.sakhtyar.intelligence.application;

import com.sakhtyar.intelligence.domain.*;
import com.sakhtyar.intelligence.domain.IntelligenceComponent.*;
import com.sakhtyar.intelligence.domain.WorkflowDefinition.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class Ai04WorkflowPolicyTest {
    private final WorkflowDagValidator validator=new WorkflowDagValidator();
    private static Step step(String id,String component,String... dependencies){return new Step(id,component,List.of(dependencies));}
    private static WorkflowDefinition plan(Step... steps){return new WorkflowDefinition("synthetic","1",List.of(steps));}
    private static IntelligenceComponent component(String id,String input,String output,boolean join){return new IntelligenceComponent(){
        public ComponentDescriptor descriptor(){return new ComponentDescriptor(id,"1",input,output,false);}
        public ComponentResult execute(ComponentContext c){return new ComponentResult("synthetic",Map.of());}
        public boolean acceptsMultipleInputs(){return join;}
        public boolean acceptsIncompleteDependencies(){return join;}
    };}
    @Test void duplicateDependencyRejected(){assertThrows(IllegalArgumentException.class,()->validator.validate(plan(step("a","a"),step("b","b","a","a"))));}
    @Test void cycleRejected(){assertThrows(IllegalArgumentException.class,()->validator.validate(plan(step("a","a","b"),step("b","b","a"))));}
    @Test void missingDependencyRejected(){assertThrows(IllegalArgumentException.class,()->validator.validate(plan(step("a","a","missing"))));}
    @Test void duplicateNodeRejected(){assertThrows(IllegalArgumentException.class,()->validator.validate(plan(step("a","a"),step("a","a"))));}
    @Test void rootConditionRejected(){assertThrows(IllegalArgumentException.class,()->validator.validate(plan(new Step("a","a",List.of(),Condition.ANY_SUCCESS,null))));}
    @Test void deterministicLevels(){assertEquals(List.of(List.of("b","a"),List.of("join")),validator.levels(plan(step("join","j","a","b"),step("b","b"),step("a","a"))).stream().map(l->l.stream().map(Step::id).toList()).toList());}
    @Test void schemaMismatch(){var registry=new ComponentRegistry(List.of(component("a","ROOT","ONE",false),component("b","TWO","END",false)));assertThrows(IllegalArgumentException.class,()->WorkflowExecutionPolicy.validateContracts(plan(step("a","a"),step("b","b","a")),registry));}
    @Test void unknownComponentRejected(){assertThrows(IllegalArgumentException.class,()->WorkflowExecutionPolicy.validateContracts(plan(step("a","missing")),new ComponentRegistry(List.of())));}
    @Test void versionMismatch(){var registry=new ComponentRegistry(List.of(component("a","ROOT","ONE",false)));assertThrows(IllegalArgumentException.class,()->WorkflowExecutionPolicy.validateContracts(plan(new Step("a","a",List.of(),Condition.ALL_SUCCESS,"2")),registry));}
    @Test void duplicateRegistryRejected(){assertThrows(IllegalStateException.class,()->new ComponentRegistry(List.of(component("a","R","X",false),component("a","R","X",false))));}
    @Test void joinMustOptIn(){var registry=new ComponentRegistry(List.of(component("a","R","X",false),component("b","R","X",false),component("j","X","END",false)));assertThrows(IllegalArgumentException.class,()->WorkflowExecutionPolicy.validateContracts(plan(step("a","a"),step("b","b"),step("j","j","a","b")),registry));}
    @Test void conditionMustOptIn(){var registry=new ComponentRegistry(List.of(component("a","R","X",false),component("b","X","END",false)));assertThrows(IllegalArgumentException.class,()->WorkflowExecutionPolicy.validateContracts(plan(step("a","a"),new Step("b","b",List.of("a"),Condition.ANY_SUCCESS,null)),registry));}
    @Test void strictConditionStopsPartial(){assertFalse(WorkflowExecutionPolicy.eligible(step("b","b","a"),Map.of("a",Outcome.PARTIAL)));}
    @Test void conditionalJoinFiltersIncomplete(){var s=new Step("j","j",List.of("b","a","c"),Condition.ANY_SUCCESS,null);var statuses=Map.of("a",Outcome.COMPLETED,"b",Outcome.COMPLETED,"c",Outcome.PARTIAL);assertTrue(WorkflowExecutionPolicy.eligible(s,statuses));assertEquals(List.of("b","a"),new ArrayList<>(WorkflowExecutionPolicy.dependencyOutputs(s,Map.of("a","A","b","B","c","C"),statuses).keySet()));}
    @Test void approvalAndCancellationAreBarriers(){var s=new Step("j","j",List.of("a","b"),Condition.ANY_SUCCESS,null);for(var state:List.of(Outcome.APPROVAL_REQUIRED,Outcome.CANCELLED))assertFalse(WorkflowExecutionPolicy.eligible(s,Map.of("a",Outcome.COMPLETED,"b",state)));}
    @Test void aggregateDoesNotHideFailure(){assertEquals(Outcome.FAILED,WorkflowExecutionPolicy.aggregate(List.of(Outcome.COMPLETED,Outcome.FAILED,Outcome.SKIPPED)));assertEquals(Outcome.PARTIAL,WorkflowExecutionPolicy.aggregate(List.of(Outcome.COMPLETED,Outcome.SKIPPED)));}
    @Test void snapshotDefensiveCopy(){var nested=new ArrayList<>(List.of("first"));var frozen=WorkflowInputSnapshot.copy(Map.of("nested",nested));nested.add("second");assertEquals(List.of("first"),frozen.get("nested"));assertThrows(UnsupportedOperationException.class,()->frozen.put("a",1));}
    @Test void snapshotRejectsCycle(){var map=new HashMap<String,Object>();map.put("cycle",map);assertThrows(IllegalArgumentException.class,()->WorkflowInputSnapshot.copy(map));}
    @Test void parallelRealOverlapAndStableOrder() throws Exception {
        var both=new CountDownLatch(2);var secondDone=new CountDownLatch(1);
        try(var p=new WorkflowParallelExecutor()){
            Callable<String> first=()->{both.countDown();assertTrue(both.await(2,TimeUnit.SECONDS));assertTrue(secondDone.await(2,TimeUnit.SECONDS));return "first";};
            Callable<String> second=()->{both.countDown();assertTrue(both.await(2,TimeUnit.SECONDS));secondDone.countDown();return "second";};
            assertEquals(List.of("first","second"),p.execute(List.of(first,second),()->TimeUnit.SECONDS.toNanos(3)));
        }
    }
    @Test void parallelTimeoutInterruptsCooperativeWorker() throws Exception {
        var started=new CountDownLatch(1);var interrupted=new CountDownLatch(1);
        try(var p=new WorkflowParallelExecutor()){
            var deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(750);
            Callable<String> blocked=()->{started.countDown();try{Thread.sleep(10000);return "late";}catch(InterruptedException ex){interrupted.countDown();throw ex;}};
            assertThrows(CancellationException.class,()->p.execute(List.of(blocked),()->deadline-System.nanoTime()));
            assertTrue(started.await(1,TimeUnit.SECONDS));assertTrue(interrupted.await(2,TimeUnit.SECONDS));
        }
    }
    @Test void parallelRejectsUnboundedWidth(){try(var p=new WorkflowParallelExecutor()){assertThrows(IllegalArgumentException.class,()->p.execute(Collections.nCopies(5,()->"x"),()->1000000000L));}}
    @Test void descriptorDriftRejected(){var version=new java.util.concurrent.atomic.AtomicReference<>("1");var component=new IntelligenceComponent(){public ComponentDescriptor descriptor(){return new ComponentDescriptor("a",version.get(),"X","X",false);}public ComponentResult execute(ComponentContext c){return new ComponentResult("x",Map.of());}};var registry=new ComponentRegistry(List.of(component));version.set("2");assertThrows(IllegalStateException.class,()->registry.find("a"));}
}

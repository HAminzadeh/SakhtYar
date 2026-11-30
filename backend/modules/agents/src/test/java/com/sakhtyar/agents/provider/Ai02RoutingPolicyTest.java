package com.sakhtyar.agents.provider;
import java.net.URI;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.sakhtyar.agents.provider.AiRoutingPolicy.*;
class Ai02RoutingPolicyTest {
    private static final UUID ID=UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final RuntimeProfile PROFILE=new RuntimeProfile("synthetic",URI.create("http://127.0.0.1:11434"),4096,128,1000,true,false,false);
    private static final Target PRIMARY=new Target("ollama",ID,Kind.PRIMARY);
    private static final Target FALLBACK=new Target("backup",null,Kind.FALLBACK);
    private static final Target CANARY=new Target("canary",null,Kind.CANARY);
    private Route route(boolean on,boolean json,boolean tools,boolean vision,BigDecimal cost){return new Route(on,"PRIMARY_FALLBACK",PRIMARY,FALLBACK,CANARY,100,10_000,json,tools,vision,true,cost);}
    private CatalogModel model(UUID id,String name,boolean pe,boolean me,String lifecycle,String environment,String endpoint,Integer context,Integer out,boolean json){return new CatalogModel(id,name,pe,me,lifecycle,environment,endpoint,context,out,json,true,true);}
    private CatalogModel good(){return model(ID,"synthetic",true,true,"ACTIVE","LOCAL",null,4096,128,true);}
    private Decision check(Route r,CatalogModel m){return evaluate(r,PRIMARY,PROFILE,m,200,9000);}
    @Test void eligible(){assertEquals(Decision.ELIGIBLE,check(route(true,true,false,false,null),good()));}
    @Test void disabledRoute(){assertTrue(order(route(false,false,false,false,null),ID,true).isEmpty());}
    @Test void canaryRequiresApproval(){assertEquals(List.of(PRIMARY,FALLBACK),order(route(true,false,false,false,null),ID,false));}
    @Test void approvedCanaryDeterministic(){var r=route(true,false,false,false,null);assertEquals(List.of(CANARY,PRIMARY,FALLBACK),order(r,ID,true));assertEquals(order(r,ID,true),order(r,ID,true));}
    @Test void zeroWeightNeverCanary(){var r=new Route(true,"PRIMARY_FALLBACK",PRIMARY,FALLBACK,CANARY,0,10000,false,false,false,true,null);assertEquals(List.of(PRIMARY,FALLBACK),order(r,ID,true));}
    @Test void deduplicateSameModel(){var r=new Route(true,"PRIMARY_FALLBACK",PRIMARY,new Target(" OLLAMA ",ID,Kind.FALLBACK),null,0,10000,false,false,false,true,null);assertEquals(List.of(PRIMARY),order(r,ID,false));}
    @Test void disabledProvider(){assertEquals(Decision.DISABLED,check(route(true,false,false,false,null),model(ID,"synthetic",false,true,"ACTIVE","LOCAL",null,null,null,true)));}
    @Test void disabledModel(){assertEquals(Decision.DISABLED,check(route(true,false,false,false,null),model(ID,"synthetic",true,false,"ACTIVE","LOCAL",null,null,null,true)));}
    @Test void inactiveLifecycle(){assertEquals(Decision.DISABLED,check(route(true,false,false,false,null),model(ID,"synthetic",true,true,"DRAFT","LOCAL",null,null,null,true)));}
    @Test void modelMismatch(){assertEquals(Decision.MODEL_MISMATCH,check(route(true,false,false,false,null),model(UUID.randomUUID(),"synthetic",true,true,"ACTIVE","LOCAL",null,null,null,true)));}
    @Test void cloudDenied(){assertEquals(Decision.NOT_LOCAL,check(route(true,false,false,false,null),model(ID,"synthetic",true,true,"ACTIVE","CLOUD",null,null,null,true)));}
    @Test void endpointMismatch(){assertEquals(Decision.ENDPOINT_MISMATCH,check(route(true,false,false,false,null),model(ID,"synthetic",true,true,"ACTIVE","LOCAL","http://127.0.0.1:9999",null,null,true)));}
    @Test void missingJson(){assertEquals(Decision.CAPABILITY_MISMATCH,check(route(true,true,false,false,null),model(ID,"synthetic",true,true,"ACTIVE","LOCAL",null,null,null,false)));}
    @Test void toolsAndVisionRequireRuntimeSupport(){assertEquals(Decision.CAPABILITY_MISMATCH,check(route(true,false,true,false,null),good()));assertEquals(Decision.CAPABILITY_MISMATCH,check(route(true,false,false,true,null),good()));}
    @Test void contextLimit(){assertEquals(Decision.CONTEXT_LIMIT,evaluate(route(true,false,false,false,null),PRIMARY,PROFILE,good(),4000,9000));}
    @Test void outputLimit(){assertEquals(Decision.OUTPUT_LIMIT,check(route(true,false,false,false,null),model(ID,"synthetic",true,true,"ACTIVE","LOCAL",null,null,64,true)));}
    @Test void unknownCostDenied(){assertEquals(Decision.COST_UNKNOWN,check(route(true,false,false,false,BigDecimal.ZERO),good()));}
    @Test void deadline(){assertEquals(Decision.DEADLINE,evaluate(route(true,false,false,false,null),PRIMARY,PROFILE,good(),200,0));}
    @Test void exactResponseModel(){assertTrue(responseModelMatches("synthetic","synthetic:latest"));assertFalse(responseModelMatches("synthetic:1","synthetic:2"));}
    @Test void existingPersianPromptEstimateFitsDefaultContext(){assertTrue(estimateTokens(3479+150,2637+100)+128<2048);}
    @Test void breakerOpensAndResets(){AtomicLong now=new AtomicLong();var b=new AiCircuitGate(now::get);for(int i=0;i<3;i++){assertTrue(b.permits("synthetic"));b.transientFailure("synthetic");}assertFalse(b.permits("synthetic"));assertTrue(b.permits("other"));now.set(30_000_000_000L);assertTrue(b.permits("synthetic"));b.success("synthetic");assertTrue(b.permits("synthetic"));}
}

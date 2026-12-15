package com.sakhtyar.agents.control;

import java.time.*;
import java.util.*;
import static com.sakhtyar.agents.control.RouteChangeRules.*;

/** Dependency-free policy tests; no database, model, network or filesystem mutation. */
public final class Ai11ControlSelfTest {
    private static final UUID ID=UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID P=UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID M=UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static int passed;
    private static final class TestClock extends Clock {
        Instant value=Instant.parse("2026-01-01T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return value;}
    }
    private static Config c(String agent,UUID provider,UUID model,int weight,String strategy,int timeout,int retry,boolean local,String cap,Long latency,boolean enabled){
        return new Config(agent,provider,model,null,null,null,null,weight,strategy,timeout,retry,false,false,false,local,cap,latency,enabled);
    }
    private static Config valid(){return c("persian",P,M,0,"PRIMARY_FALLBACK",90,1,true,"12.340000",1000L,true);}
    private static void must(boolean condition){if(!condition)throw new AssertionError("condition failed");}
    private static void invalid(Runnable r){try{r.run();}catch(IllegalArgumentException ex){return;}throw new AssertionError("expected rejection");}
    private static void check(String name,Runnable r){r.run();passed++;System.out.println("[PASS] "+name);}
    public static void main(String[] args){
        passed=0;
        Set<String> admin=Set.of("ROLE_ADMIN","AI_MANAGE");
        check("admin permission",()->must(permitted(true,false,"admin",admin)));
        check("anonymous denied",()->must(!permitted(true,true,"admin",admin)));
        check("unauthenticated denied",()->must(!permitted(false,false,"admin",admin)));
        check("nonadmin with AI_MANAGE denied",()->must(!permitted(true,false,"analyst",Set.of("AI_MANAGE"))));
        check("admin without AI_MANAGE denied",()->must(!permitted(true,false,"admin",Set.of("ROLE_ADMIN"))));
        check("TEST role denied even with admin grants",()->must(!permitted(true,false,"tester",Set.of("ROLE_ADMIN","AI_MANAGE","ROLE_TESTER"))));
        check("missing actor denied",()->must(!permitted(true,false,"",admin)));
        check("valid route and canonical agent",()->{var x=valid();x.validate();must(x.agentCode().equals("PERSIAN"));});
        check("cost decimal preserved exactly",()->must(valid().maxCostPerRequest().equals("12.34")));
        check("large decimal precision preserved",()->must(c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",1,0,true,"999999999999.999999",null,false).maxCostPerRequest().equals("999999999999.999999")));
        check("invalid agent rejected",()->invalid(()->c("PERSIAN;DROP",P,M,0,"PRIMARY_FALLBACK",90,1,true,null,null,true)));
        check("unsupported strategy rejected",()->invalid(()->c("PERSIAN",P,M,0,"ARBITRARY",90,1,true,null,null,true).validate()));
        check("enabled nonlocal route rejected",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",90,1,false,null,null,true).validate()));
        check("enabled route requires primary",()->invalid(()->c("PERSIAN",null,null,0,"PRIMARY_FALLBACK",90,1,true,null,null,true).validate()));
        check("model without provider rejected",()->invalid(()->c("PERSIAN",null,M,0,"PRIMARY_FALLBACK",90,1,true,null,null,false).validate()));
        check("canary without target rejected",()->invalid(()->c("PERSIAN",P,M,1,"CANARY",90,1,true,null,null,true).validate()));
        check("negative canary weight rejected",()->invalid(()->c("PERSIAN",P,M,-1,"CANARY",90,1,true,null,null,true).validate()));
        check("invalid timeout rejected",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",301,1,true,null,null,true).validate()));
        check("retry bound enforced",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",90,2,true,null,null,true).validate()));
        check("latency bound enforced",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",90,1,true,null,0L,true).validate()));
        check("negative cost rejected",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",90,1,true,"-1",null,true)));
        check("exponent cost rejected",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",90,1,true,"1e999999999",null,true)));
        check("fraction precision bound",()->invalid(()->c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",90,1,true,"1.1234567",null,true)));
        check("empty create stamp accepted",()->must(matches(new Stamp(null,0),new Stamp(null,0))));
        check("invalid stamp rejected",()->invalid(()->new Stamp(ID,0)));
        check("concurrent revision conflict",()->must(!matches(new Stamp(ID,1),new Stamp(ID,2))));
        check("delete/recreate identity conflict",()->must(!matches(new Stamp(ID,1),new Stamp(P,1))));
        var clock=new TestClock();var signer=new Signer(clock);var stamp=new Stamp(ID,7);var config=valid();var receipt=signer.issue("admin",stamp,config,"CHANGE");
        check("review receipt accepted",()->must(signer.verify("admin",stamp,config,"CHANGE",receipt)));
        check("cross-actor receipt rejected",()->must(!signer.verify("other",stamp,config,"CHANGE",receipt)));
        check("cross-revision receipt rejected",()->must(!signer.verify("admin",new Stamp(ID,8),config,"CHANGE",receipt)));
        check("cross-target receipt rejected",()->must(!signer.verify("admin",new Stamp(P,7),config,"CHANGE",receipt)));
        check("changed configuration rejected",()->must(!signer.verify("admin",stamp,c("PERSIAN",P,M,0,"PRIMARY_FALLBACK",91,1,true,"12.34",1000L,true),"CHANGE",receipt)));
        check("changed action rejected",()->must(!signer.verify("admin",stamp,config,"UNDO",receipt)));
        check("tampered receipt rejected",()->must(!signer.verify("admin",stamp,config,"CHANGE",new Receipt(receipt.expiresAt(),"0".repeat(64)))));
        check("cross-instance receipt rejected",()->must(!new Signer(clock).verify("admin",stamp,config,"CHANGE",receipt)));
        var undo=signer.issue("admin",new Stamp(ID,8),config,"UNDO");
        check("undo bound to post-change revision",()->must(signer.verify("admin",new Stamp(ID,8),config,"UNDO",undo)&&!signer.verify("admin",new Stamp(ID,9),config,"UNDO",undo)));
        var prompt=signer.issueFor("admin",List.of("PROMPT","candidate-hash","active-id","PUBLISH"));
        check("prompt receipt purpose binding",()->must(!signer.verify("admin",stamp,config,"CHANGE",prompt)));
        check("prompt concurrent activation conflict",()->must(!signer.verifyFor("admin",List.of("PROMPT","candidate-hash","new-active-id","PUBLISH"),prompt)));
        check("prompt action separation",()->must(!signer.verifyFor("admin",List.of("PROMPT","candidate-hash","active-id","STAGE"),prompt)));
        clock.value=clock.value.plusSeconds(120);
        check("expired receipt rejected",()->must(!signer.verify("admin",stamp,config,"CHANGE",receipt)));
        System.out.println("AI11_CONTROL_CORE passed="+passed);
        if(passed!=40)throw new AssertionError("Unexpected test count "+passed);
    }
}

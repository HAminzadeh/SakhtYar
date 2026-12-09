package com.sakhtyar.aicapabilities;
import com.sakhtyar.agentcontracts.AiCapabilityPort;
import com.sakhtyar.agentcontracts.ContractSchemas;
import java.time.Instant;
import java.util.UUID;
public final class DisabledCapabilityPortChecks {
    private static AiCapabilityPort.ExecutionBinding binding(){
        UUID id=UUID.fromString("00000000-0000-4000-8000-000000000001");
        return new AiCapabilityPort.ExecutionBinding("synthetic-actor","fixture",
            new ContractSchemas.DeclaredHeader(id,id,id,id,"TEST","fa-IR","FIXTURE",null,id,id),
            Instant.parse("2026-01-01T00:00:00Z"));
    }
    public static void allCodesDenied(){
        var p=new DisabledCapabilityPort();
        for(var code:AiCapabilityPort.Code.values()){
            var r=p.invoke(new AiCapabilityPort.Invocation(code,"1.0",new byte[]{1}),binding());
            if(r.status()!=AiCapabilityPort.Status.DISABLED || r.xml()!=null || !r.code().equals("AI_CAPABILITY_NOT_ENABLED"))throw new AssertionError("Unexpected execution");
        }
    }
    public static void nullDenied(){try{new DisabledCapabilityPort().invoke(null,binding());}catch(NullPointerException expected){return;}throw new AssertionError("null accepted");}
    public static void main(String[] args){allCodesDenied();System.out.println("[PASS] allCodesDenied");nullDenied();System.out.println("[PASS] nullDenied");}
}

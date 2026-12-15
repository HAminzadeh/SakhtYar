package com.sakhtyar.agents.provider;

/** Test source only. Loopback protocol tests need the same non-inheritable permit as the Gateway.
 * Never register as a Spring bean or include in production sources.
 */
public final class Ai12SyntheticPermit {
    private Ai12SyntheticPermit(){}
    public static AiModelProvider.AiModelResponse generate(AiModelProvider p,AiModelProvider.AiModelRequest r){
        var a=AiExecutionAdmission.capture();a.requireModelUse();
        return ModelInvocationPermit.invoke(p,r,a::requireUnchanged,()->p.generate(r));
    }
}

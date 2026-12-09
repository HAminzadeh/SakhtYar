package com.sakhtyar.aicapabilities;

import com.sakhtyar.agentcontracts.AiCapabilityPort;
import java.util.Objects;

/** Explicit deny-all sample, deliberately not a Spring bean or app wiring.
 * It cannot read data, call a provider, reserve money or authorize any action.
 */
public final class DisabledCapabilityPort implements AiCapabilityPort {
    @Override public Result invoke(Invocation request, ExecutionBinding binding) {
        Objects.requireNonNull(request);
        Objects.requireNonNull(binding);
        return new Result(Status.DISABLED,"AI_CAPABILITY_NOT_ENABLED",null);
    }
}

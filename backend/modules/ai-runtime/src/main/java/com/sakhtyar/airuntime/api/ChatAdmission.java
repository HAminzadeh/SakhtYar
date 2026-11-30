package com.sakhtyar.airuntime.api;

/** Must be provided by trusted server code. Never bind this policy to model input.
 * No default implementation or permissive Spring bean is registered.
 */
@FunctionalInterface
public interface ChatAdmission {
    void requireAllowed();
}

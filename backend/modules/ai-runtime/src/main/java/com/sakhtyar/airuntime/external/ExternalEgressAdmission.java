package com.sakhtyar.airuntime.external;

import com.sakhtyar.airuntime.api.ChatInput;

/** Trusted server policy. Must bind approval to the exact request, provider, model, destination,
 * authenticated principal, REAL scope and case ACL. Must reject TEST and unapproved/expired data.
 * Rechecked before send and response; a check must not itself consume an approval or perform I/O to LLMs.
 * No production implementation is registered in AI-01; do not substitute a permissive bean.
 */
@FunctionalInterface
public interface ExternalEgressAdmission {
    void requireAllowed(ExternalModelSettings settings, ChatInput input);
}

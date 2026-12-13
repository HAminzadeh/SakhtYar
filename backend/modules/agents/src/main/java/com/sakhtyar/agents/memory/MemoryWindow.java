package com.sakhtyar.agents.memory;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/**
 * Deterministic read projection, NOT a model tokenizer, a prompt, or confirmed case facts.
 */
public final class MemoryWindow {
    public static final int MAX_MESSAGES = 32;
    public static final int MAX_BYTES = 8192;
    public static final int MIN_BYTES = 256;
    public static final int ENTRY_ALLOWANCE = 128;
    public static final int POLICY_VERSION = 1;

    private MemoryWindow() {
    }

    /**
     * Null content means the adapter omitted an oversized value before transferring it.
     */
    public record Entry(UUID id, String role, String content, Instant createdAt) {
        public Entry {
            Objects.requireNonNull(id);
            Objects.requireNonNull(createdAt);
        }

        @Override
        public String toString() {
            return "Entry[redacted]";
        }
    }

    public record Window(List<Entry> messages, boolean truncated, int accountedBytes,
                         int budgetBytes, List<UUID> sourceMessageIds) {
        public Window {
            messages = List.copyOf(messages);
            sourceMessageIds = List.copyOf(sourceMessageIds);
        }

        @Override
        public String toString() {
            return "Window[count=" + messages.size() + ", truncated=" + truncated + "]";
        }
    }

    public static void validateBudget(int bytes) {
        if (bytes < MIN_BYTES || bytes > MAX_BYTES) throw new IllegalArgumentException("MEMORY_BUDGET_INVALID");
    }

    /**
     * Input is newest-first, already bounded by the adapter. Keep a contiguous suffix.
     * Never cut a message, infer a fact, or skip a large recent message to include older ones.
     * Explicit current-request constraints must remain outside this projection.
     */
    public static Window assemble(List<Entry> newestFirst, int budget, Instant cutoff, Instant asOf) {
        validateBudget(budget);
        Objects.requireNonNull(newestFirst);
        Objects.requireNonNull(cutoff);
        Objects.requireNonNull(asOf);
        if (cutoff.isAfter(asOf) || newestFirst.size() > MAX_MESSAGES + 1)
            throw new IllegalArgumentException("MEMORY_INPUT_INVALID");
        var ids = new HashSet<UUID>();
        Instant last = asOf;
        for (Entry entry : newestFirst) {
            if (entry == null || !ids.add(entry.id()) || entry.createdAt().isAfter(last)
                || entry.createdAt().isBefore(cutoff))
                throw new IllegalArgumentException("MEMORY_SOURCE_INVALID");
            last = entry.createdAt();
        }
        var kept = new ArrayList<Entry>();
        int used = 0;
        for (Entry entry : newestFirst) {
            if (kept.size() == MAX_MESSAGES || entry.content() == null
                || !("USER".equals(entry.role()) || "ASSISTANT".equals(entry.role()))) break;
            if (entry.content().length() > MAX_BYTES) break;
            int cost = entry.content().getBytes(StandardCharsets.UTF_8).length + ENTRY_ALLOWANCE;
            if (cost > budget - used) break;
            kept.add(entry);
            used += cost;
        }
        Collections.reverse(kept);
        return new Window(kept, kept.size() < newestFirst.size(), used, budget,
            kept.stream().map(Entry::id).toList());
    }
}

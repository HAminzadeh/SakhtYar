package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.agents.core.AgentType;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.LongSupplier;

/**
 * Request-local, synchronous execution. No cache, model-controlled scope, retries or write tools.
 */
public final class ToolExecutionPipeline {
    public enum Status {
        SUCCESS, NEEDS_INPUT, PARTIAL, DENIED, UNKNOWN_TOOL, INVALID_ARGUMENTS, VERSION_MISMATCH,
        BUDGET_EXHAUSTED, TIMEOUT, CANCELLED, DOMAIN_ERROR, OUTPUT_REJECTED, AUDIT_FAILURE, MODEL_UNAVAILABLE, INVALID_SELECTION
    }

    public record Result(UUID correlationId, String toolId, String version, Status status, Map<String, Object> data,
                         List<String> missingFields, long durationMs, boolean untrustedData) {
    }

    record Binding(UUID caseId, AgentType task, Set<String> permissions, Object authentication, String actor,
                   UUID correlation) {
        Binding {
            Objects.requireNonNull(caseId);
            Objects.requireNonNull(task);
            permissions = Set.copyOf(permissions);
            Objects.requireNonNull(authentication);
            Objects.requireNonNull(actor);
            Objects.requireNonNull(correlation);
        }
    }

    interface Guard {
        Binding capture(UUID caseId, AgentType task);

        void recheck(Binding binding);
    }

    interface Reader {
        Map<String, Object> read(ToolSpec spec, UUID caseId);
    }

    interface Trace {
        void record(UUID correlation, String toolId, String event, Status status, long durationMs);
    }

    static final class MissingData extends RuntimeException {
        MissingData() {
            super("TOOL_DATA_MISSING");
        }
    }

    private static final long SESSION_NANOS = 30_000_000_000L;
    private static final int MAX_CALLS = 4;
    private final Guard guard;
    private final Reader reader;
    private final Trace trace;
    private final LongSupplier clock;

    ToolExecutionPipeline(Guard guard, Reader reader, Trace trace, LongSupplier clock) {
        this.guard = Objects.requireNonNull(guard);
        this.reader = Objects.requireNonNull(reader);
        this.trace = Objects.requireNonNull(trace);
        this.clock = Objects.requireNonNull(clock);
    }

    final class Session implements AutoCloseable {
        private final Binding binding;
        private final long started;
        private final Thread owner = Thread.currentThread();
        private boolean closed;
        private int calls;
        private boolean selectionUsed;

        private Session(Binding binding) {
            this.binding = binding;
            this.started = clock.getAsLong();
        }

        private void check() {
            if (closed || owner != Thread.currentThread()) throw new SecurityException("TOOL_SCOPE_DENIED");
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("TOOL_CANCELLED");
            if (clock.getAsLong() - started >= SESSION_NANOS) throw new Expired();
            guard.recheck(binding);
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("TOOL_CANCELLED");
            if (clock.getAsLong() - started >= SESSION_NANOS) throw new Expired();
        }

        @Override
        public void close() {
            if (owner != Thread.currentThread()) throw new SecurityException("TOOL_SCOPE_DENIED");
            closed = true;
        }
    }

    static final class Expired extends RuntimeException {
    }

    Session open(UUID caseId, AgentType task) {
        return new Session(guard.capture(Objects.requireNonNull(caseId), Objects.requireNonNull(task)));
    }

    List<ToolSpec.Descriptor> catalog(Session s, String query) {
        s.check();
        if (query != null && query.length() > 100) throw new IllegalArgumentException("TOOL_QUERY_LIMIT");
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        return Arrays.stream(ToolSpec.values()).filter(x -> x.eligible(s.binding.task(), s.binding.permissions()))
            .map(ToolSpec::descriptor).filter(x -> q.isEmpty() || x.id().contains(q) || x.description().toLowerCase(Locale.ROOT).contains(q))
            .sorted(Comparator.comparing(ToolSpec.Descriptor::id)).limit(8).toList();
    }

    /**
     * Only exact identifier from the filtered catalogue is accepted. No JSON, code fence or prompt command.
     */
    Result selected(Session s, String modelText) {
        try {
            s.check();
            if (modelText == null || modelText.length() > 80) return reject(s, Status.INVALID_SELECTION);
            String id = modelText.strip();
            if (catalog(s, null).stream().noneMatch(d -> d.id().equals(id))) return reject(s, Status.INVALID_SELECTION);
            return execute(s, s.binding.caseId(), id, ToolSpec.VERSION, Map.of());
        } catch (Expired ex) {
            return reject(s, Status.TIMEOUT);
        } catch (CancellationException ex) {
            return reject(s, Status.CANCELLED);
        } catch (SecurityException ex) {
            return reject(s, Status.DENIED);
        }
    }

    void beginSelection(Session s) {
        s.check();
        if (s.selectionUsed) throw new IllegalStateException("TOOL_SELECTION_LIMIT");
        s.selectionUsed = true;
    }

    Result reject(Session s, Status status) {
        // Metadata only; a rejected/expired caller must not write through the persistent actor audit.
        System.getLogger(ToolExecutionPipeline.class.getName()).log(System.Logger.Level.DEBUG,
            "tool_rejected correlation={0} status={1}", s.binding.correlation(), status.name());
        return result(s, "", status, Map.of(), List.of(), 0);
    }

    Result execute(Session s, UUID requestedCase, String id, String version, Map<String, Object> arguments) {
        long start = clock.getAsLong();
        ToolSpec spec = null;
        try {
            s.check();
            if (s.calls++ >= MAX_CALLS) return reject(s, Status.BUDGET_EXHAUSTED);
            if (!s.binding.caseId().equals(requestedCase)) return reject(s, Status.DENIED);
            if (id == null || id.length() > 80 || !id.matches("[a-z][a-z0-9-]{0,63}"))
                return reject(s, Status.INVALID_ARGUMENTS);
            spec = ToolSpec.find(id).orElse(null);
            if (spec == null) return reject(s, Status.UNKNOWN_TOOL);
            if (!spec.eligible(s.binding.task(), s.binding.permissions())) return reject(s, Status.DENIED);
            if (!ToolSpec.VERSION.equals(version)) return reject(s, Status.VERSION_MISMATCH);
            if (arguments == null || !arguments.isEmpty()) return reject(s, Status.INVALID_ARGUMENTS);
            try {
                trace.record(s.binding.correlation(), spec.id(), "START", Status.SUCCESS, 0);
            } catch (RuntimeException ex) {
                return reject(s, Status.AUDIT_FAILURE);
            }
            s.check();
            Map<String, Object> raw;
            try {
                raw = reader.read(spec, s.binding.caseId());
            } catch (MissingData ex) {
                return finish(s, spec, Status.NEEDS_INPUT, Map.of(), new ArrayList<>(new TreeSet<>(spec.required())), start);
            } catch (SecurityException ex) {
                return finish(s, spec, Status.DENIED, Map.of(), List.of(), start);
            } catch (CancellationException ex) {
                return reject(s, Status.CANCELLED);
            } catch (RuntimeException ex) {
                return finish(s, spec, Status.DOMAIN_ERROR, Map.of(), List.of(), start);
            }
            s.check();
            if (elapsed(start) >= ToolSpec.TIMEOUT_MS)
                return finish(s, spec, Status.TIMEOUT, Map.of(), List.of(), start);
            Map<String, Object> safe;
            try {
                safe = ToolOutput.validate(spec, raw);
            } catch (RuntimeException ex) {
                return finish(s, spec, Status.OUTPUT_REJECTED, Map.of(), List.of(), start);
            }
            var missing = new TreeSet<>(spec.required());
            missing.removeAll(safe.keySet());
            Status status = safe.isEmpty() ? Status.NEEDS_INPUT : missing.isEmpty() ? Status.SUCCESS : Status.PARTIAL;
            if (spec == ToolSpec.FEASIBILITY_SUMMARY && !"FEASIBLE".equals(safe.get("status")) && status == Status.SUCCESS)
                status = Status.PARTIAL;
            if (spec == ToolSpec.REGULATION_EVIDENCE && status == Status.SUCCESS &&
                (Boolean.TRUE.equals(safe.get("reviewRequired")) || java.math.BigDecimal.ZERO.equals(safe.get("verifiedRuleCount"))))
                status = Status.PARTIAL;
            if (spec == ToolSpec.CONTRACT_REVIEW && safe.get("missingClauseCount") instanceof java.math.BigDecimal n && n.signum() > 0 && status == Status.SUCCESS)
                status = Status.PARTIAL;
            if (spec == ToolSpec.PARTICIPATION_SHARES && safe.get("allocations") instanceof List<?> list && list.isEmpty() && status == Status.SUCCESS)
                status = Status.PARTIAL;
            return finish(s, spec, status, safe, List.copyOf(missing), start);
        } catch (Expired ex) {
            return reject(s, Status.TIMEOUT);
        } catch (CancellationException ex) {
            return reject(s, Status.CANCELLED);
        } catch (SecurityException ex) {
            return reject(s, Status.DENIED);
        }
    }

    private Result finish(Session s, ToolSpec spec, Status status, Map<String, Object> data, List<String> missing, long start) {
        s.check();
        if (elapsed(start) >= ToolSpec.TIMEOUT_MS) {
            status = Status.TIMEOUT;
            data = Map.of();
            missing = List.of();
        }
        try {
            trace.record(s.binding.correlation(), spec.id(), "FINISH", status, elapsed(start));
        } catch (RuntimeException ex) {
            return reject(s, Status.AUDIT_FAILURE);
        }
        s.check();
        if (elapsed(start) >= ToolSpec.TIMEOUT_MS) return reject(s, Status.TIMEOUT);
        return result(s, spec.id(), status, data, missing, elapsed(start));
    }

    private long elapsed(long start) {
        return Math.max(0, (clock.getAsLong() - start) / 1_000_000);
    }

    private Result result(Session s, String id, Status status, Map<String, Object> data, List<String> missing, long ms) {
        return new Result(s.binding.correlation(), id, ToolSpec.VERSION, status, data, List.copyOf(missing), ms, true);
    }
}

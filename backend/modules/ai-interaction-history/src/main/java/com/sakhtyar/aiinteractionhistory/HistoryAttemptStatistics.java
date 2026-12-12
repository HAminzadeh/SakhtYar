package com.sakhtyar.aiinteractionhistory;

import java.util.*;

/** Computes bounded metrics from already authorized attempt metadata; does not fetch records or estimate cost. */
public final class HistoryAttemptStatistics {
    private HistoryAttemptStatistics() {}
    public record Attempt(String agent,String model,String outcome,boolean fallback,long latencyMs) {
        public Attempt { Objects.requireNonNull(agent); Objects.requireNonNull(model); Objects.requireNonNull(outcome); if(latencyMs<0)throw new IllegalArgumentException("HISTORY_LATENCY_INVALID"); }
    }
    public record Dimension(String agent,String model) {}
    public record Summary(long attempts,long successful,long failed,long fallback,Long p50Ms,Long p95Ms) {}
    public static Map<Dimension,Summary> summarize(List<Attempt> admitted) {
        Objects.requireNonNull(admitted);
        if(admitted.size()>10000)throw new IllegalArgumentException("HISTORY_ANALYTICS_LIMIT");
        Map<Dimension,List<Attempt>> grouped=new LinkedHashMap<>();
        for(Attempt a:admitted)grouped.computeIfAbsent(new Dimension(a.agent(),a.model()),k->new ArrayList<>()).add(a);
        Map<Dimension,Summary> result=new LinkedHashMap<>();
        grouped.forEach((key,rows)->{
            long[] times=rows.stream().mapToLong(Attempt::latencyMs).sorted().toArray();
            result.put(key,new Summary(rows.size(),rows.stream().filter(a->a.outcome().equals("SUCCESS")).count(),rows.stream().filter(a->a.outcome().equals("FAILED")).count(),rows.stream().filter(Attempt::fallback).count(),percentile(times,.5),percentile(times,.95)));
        });
        return Collections.unmodifiableMap(result);
    }
    private static long percentile(long[] sorted,double fraction){return sorted[(int)Math.ceil(sorted.length*fraction)-1];}
}

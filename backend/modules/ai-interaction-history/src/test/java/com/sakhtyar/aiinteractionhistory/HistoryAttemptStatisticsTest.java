package com.sakhtyar.aiinteractionhistory;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class HistoryAttemptStatisticsTest {
    @Test void groupsAttemptsAndComputesNearestRank() {
        var s=HistoryAttemptStatistics.summarize(List.of(new HistoryAttemptStatistics.Attempt("A","M","SUCCESS",false,10),new HistoryAttemptStatistics.Attempt("A","M","FAILED",true,90))).get(new HistoryAttemptStatistics.Dimension("A","M"));
        assertEquals(2,s.attempts());assertEquals(1,s.successful());assertEquals(1,s.failed());assertEquals(1,s.fallback());assertEquals(10L,s.p50Ms().longValue());assertEquals(90L,s.p95Ms().longValue());
    }
}

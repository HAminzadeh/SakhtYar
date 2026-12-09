package com.sakhtyar.agents.provider;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class AiBudgetAdmissionTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    @Test void noConfiguredLimitsAllowed(){when(jdbc.queryForList(anyString())).thenReturn(List.of());assertDoesNotThrow(()->AiBudgetAdmission.requireNoUnimplementedLimits(jdbc));}
    @Test void configuredLimitsFailClosed(){when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.of("id",UUID.randomUUID())));assertThrows(IllegalStateException.class,()->AiBudgetAdmission.requireNoUnimplementedLimits(jdbc));}
    @Test void unavailablePolicyStoreFailsClosed(){when(jdbc.queryForList(anyString())).thenThrow(new IllegalStateException("synthetic"));assertThrows(IllegalStateException.class,()->AiBudgetAdmission.requireNoUnimplementedLimits(jdbc));}
    @Test void nullResultFailsClosed(){when(jdbc.queryForList(anyString())).thenReturn(null);assertThrows(IllegalStateException.class,()->AiBudgetAdmission.requireNoUnimplementedLimits(jdbc));}
}

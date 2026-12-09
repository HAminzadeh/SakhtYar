package com.sakhtyar.agents.provider;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class AiRouteRevisionTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final AiRoutingCatalog catalog=new AiRoutingCatalog(jdbc);
    private final UUID id=UUID.randomUUID();
    private Map<String,Object> row(UUID routeId,long revision,boolean enabled){return Map.of("route_id",routeId,"revision",revision,"enabled",enabled,"routing_strategy","PRIMARY_FALLBACK","primary_provider","ollama");}
    private void set(Map<String,Object> r){when(jdbc.queryForList(anyString(),eq("PERSIAN"))).thenReturn(List.of(r));}
    @Test void exposesPersistedStamp(){set(row(id,7,true));var r=catalog.route("PERSIAN").orElseThrow();assertEquals(id,r.routeId());assertEquals(7L,r.revision());}
    @Test void sameValuesNewRevisionDiffer(){set(row(id,1,true));var before=catalog.route("PERSIAN").orElseThrow();set(row(id,3,true));assertNotEquals(before,catalog.route("PERSIAN").orElseThrow());}
    @Test void deletedAndRecreatedIdDiffer(){set(row(id,1,true));var before=catalog.route("PERSIAN").orElseThrow();set(row(UUID.randomUUID(),1,true));assertNotEquals(before,catalog.route("PERSIAN").orElseThrow());}
    @Test void disabledRouteKeepsStamp(){set(row(id,4,false));var r=catalog.route("PERSIAN").orElseThrow();assertFalse(r.enabled());assertEquals(4L,r.revision());}
    @Test void missingStampRejected(){set(Map.of("enabled",true));assertThrows(IllegalStateException.class,()->catalog.route("PERSIAN"));}
    @Test void invalidRevisionRejected(){set(row(id,0,true));assertThrows(IllegalStateException.class,()->catalog.route("PERSIAN"));}
    @Test void defaultRouteIsUnpersisted(){var r=AiRoutingPolicy.defaultRoute("ollama");assertNull(r.routeId());assertEquals(0L,r.revision());}
}

package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Controller contract with real Jackson serialization; no Spring context or real database. */
class Ai10CopilotControllerTest {
    private final CopilotService service=mock(CopilotService.class);
    private final CopilotController controller=new CopilotController(service,new ObjectMapper());
    @Test void boundedPersianSseAndNoStore(){
        UUID id=UUID.randomUUID();var answer=CopilotAnswers.general(Topic.GUIDE,Set.of("AGENT_USE"));
        when(service.events(id,Scope.GENERAL,null,2)).thenReturn(new Page(id,List.of(new Event(3,"answer",null,answer),new Event(4,"done","پایان بررسی",null)),true));
        var response=controller.stream(id,Scope.GENERAL,null,2);
        assertEquals(HttpStatus.OK,response.getStatusCode());assertEquals("no-store",response.getHeaders().getCacheControl());
        assertNotNull(response.getBody());assertTrue(response.getBody().contains("id: 3\nevent: copilot\ndata: "));assertTrue(response.getBody().contains("مشارکت"));
        verify(service,times(2)).events(id,Scope.GENERAL,null,2);
    }
    @Test void deniedDoesNotSerialize(){UUID id=UUID.randomUUID();when(service.events(id,Scope.CASE,id,0)).thenThrow(new SecurityException("secret"));var ex=assertThrows(ResponseStatusException.class,()->controller.stream(id,Scope.CASE,id,0));assertEquals(HttpStatus.FORBIDDEN,ex.getStatusCode());assertFalse(ex.getMessage().contains("secret"));}
    @Test void heartbeatAndJsonFallback(){UUID id=UUID.randomUUID();var page=new Page(id,List.of(),false);when(service.events(id,Scope.GENERAL,null,1)).thenReturn(page);assertEquals(": heartbeat\n\n",controller.stream(id,Scope.GENERAL,null,1).getBody());assertEquals(page,controller.events(id,Scope.GENERAL,null,1).getBody());}
}

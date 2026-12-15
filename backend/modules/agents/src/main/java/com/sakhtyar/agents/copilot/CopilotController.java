package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Bounded replayable event batches; no unvalidated live token streaming. Existing CSRF remains enabled. */
@RestController
@RequestMapping("/api/v1/agents/copilot")
public final class CopilotController {
    private final CopilotService service; private final ObjectMapper mapper;
    public CopilotController(CopilotService service,ObjectMapper mapper){this.service=service;this.mapper=mapper;}
    @GetMapping("/capability") public ResponseEntity<CopilotService.Capability> capability(@RequestParam Scope scope,@RequestParam(required=false) UUID caseId){return admitted(()->ok(service.capability(scope,caseId)));}
    @PostMapping("/runs") public ResponseEntity<Ticket> create(@RequestBody Request request){return admitted(()->ok(service.create(request)));}
    @PostMapping("/runs/{id}/execute") public ResponseEntity<Void> execute(@PathVariable UUID id,@RequestBody Request request){return admitted(()->{service.execute(id,request);return empty();});}
    @GetMapping("/runs/{id}/events") public ResponseEntity<Page> events(@PathVariable UUID id,@RequestParam Scope scope,@RequestParam(required=false) UUID caseId,@RequestParam(defaultValue="0") int after){return admitted(()->ok(service.events(id,scope,caseId,after)));}
    @GetMapping(value="/runs/{id}/stream",produces="text/event-stream") public ResponseEntity<String> stream(@PathVariable UUID id,@RequestParam Scope scope,@RequestParam(required=false) UUID caseId,@RequestParam(defaultValue="0") int after){
        return admitted(()->{Page page=service.events(id,scope,caseId,after);StringBuilder body=new StringBuilder();
            for(Event event:page.events())body.append("id: ").append(event.sequence()).append("\nevent: copilot\ndata: ").append(mapper.writeValueAsString(event)).append("\n\n");
            if(page.events().isEmpty())body.append(": heartbeat\n\n");
            if(body.length()>65536)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"COPILOT_OUTPUT_LIMIT");
            // Revalidate after serialization; no raw model or document bytes are written to the response.
            service.events(id,scope,caseId,after);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(new MediaType("text","event-stream",java.nio.charset.StandardCharsets.UTF_8)).header("X-Accel-Buffering","no").body(body.toString());});
    }
    @PostMapping("/runs/{id}/cancel") public ResponseEntity<Void> cancel(@PathVariable UUID id,@RequestParam Scope scope,@RequestParam(required=false) UUID caseId){return admitted(()->{service.cancel(id,scope,caseId);return empty();});}
    @DeleteMapping("/runs/{id}") public ResponseEntity<Void> clear(@PathVariable UUID id,@RequestParam Scope scope,@RequestParam(required=false) UUID caseId){return admitted(()->{service.clear(id,scope,caseId);return empty();});}
    private static <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    private static ResponseEntity<Void> empty(){return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();}
    private static <T> T admitted(Supplier<T> action){try{return action.get();}catch(SecurityException ex){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"COPILOT_ACCESS_DENIED");}catch(IllegalArgumentException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"COPILOT_INVALID_REQUEST");}catch(IllegalStateException ex){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"COPILOT_UNAVAILABLE");}}
}

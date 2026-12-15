package com.sakhtyar.agents.decision;

import static com.sakhtyar.agents.decision.DecisionContract.*;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Existing agents API security matcher applies. No approval, persistence, execution or send endpoint. */
@RestController
@RequestMapping("/api/v1/agents/decisions/cases/{caseId}")
public final class DecisionController {
    private final DecisionService decisions;
    public DecisionController(DecisionService decisions){this.decisions=decisions;}
    @GetMapping("/capability") public ResponseEntity<DecisionService.Capability> capability(@PathVariable UUID caseId){return call(()->decisions.capability(caseId));}
    @PostMapping("/compare") public ResponseEntity<Report> compare(@PathVariable UUID caseId,@RequestBody DecisionRequest r){return call(()->decisions.compare(caseId,r));}
    @PostMapping("/scenarios") public ResponseEntity<ScenarioReport> scenarios(@PathVariable UUID caseId,@RequestBody ScenarioRequest r){return call(()->decisions.scenarios(caseId,r));}
    @PostMapping("/negotiation-draft") public ResponseEntity<NegotiationDraft> draft(@PathVariable UUID caseId,@RequestBody NegotiationRequest r){return call(()->decisions.negotiation(caseId,r));}
    private static <T> ResponseEntity<T> call(Supplier<T> action){try{return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(action.get());}
        catch(IllegalArgumentException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"DECISION_INVALID_INPUT_OR_SOURCE");}
        catch(CancellationException ex){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"DECISION_CANCELLED_OR_EXPIRED");}
        catch(SecurityException ex){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"DECISION_ACCESS_DENIED");}}
}

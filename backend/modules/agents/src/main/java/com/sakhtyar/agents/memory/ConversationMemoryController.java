package com.sakhtyar.agents.memory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agents/conversations/{conversationId}/memory")
public class ConversationMemoryController {
    private final ConversationMemoryService memory;
    public ConversationMemoryController(ConversationMemoryService memory) { this.memory = memory; }

    public record OptIn(@NotNull @Min(0) Long expectedRevision, @NotNull @Min(1) @Max(30) Integer retentionDays) {}
    @GetMapping("/status")
    public ResponseEntity<ConversationMemoryService.Status> status(@PathVariable UUID conversationId,
            @RequestParam(required = false) UUID caseId) {
        return noStore(memory.status(conversationId, caseId));
    }
    @PutMapping("/preference")
    public ResponseEntity<ConversationMemoryService.Status> optIn(@PathVariable UUID conversationId,
            @RequestParam(required = false) UUID caseId, @Valid @RequestBody OptIn request) {
        return noStore(memory.optIn(conversationId, caseId, request.expectedRevision(), request.retentionDays()));
    }
    @DeleteMapping("/preference")
    public ResponseEntity<ConversationMemoryService.Status> optOut(@PathVariable UUID conversationId,
            @RequestParam(required = false) UUID caseId, @RequestParam long expectedRevision) {
        return noStore(memory.optOut(conversationId, caseId, expectedRevision));
    }
    @GetMapping("/context")
    public ResponseEntity<ConversationMemoryService.Snapshot> context(@PathVariable UUID conversationId,
            @RequestParam(required = false) UUID caseId, @RequestParam(defaultValue = "4096") int budgetBytes) {
        return noStore(memory.context(conversationId, caseId, budgetBytes));
    }
    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}

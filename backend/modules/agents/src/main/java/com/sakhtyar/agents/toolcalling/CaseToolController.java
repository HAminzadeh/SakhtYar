package com.sakhtyar.agents.toolcalling;

import com.sakhtyar.agents.core.AgentType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** New additive case-bound API. Model selection disabled by default; no write endpoint. */
@RestController
@RequestMapping("/api/v1/agents/tools/cases/{caseId}")
public final class CaseToolController {
    private final CaseToolService tools;
    public CaseToolController(CaseToolService tools){this.tools=tools;}
    public record ReadRequest(@NotNull AgentType task,@NotBlank @Size(max=64) String toolId,@NotBlank @Size(max=16) String version,@NotNull @Size(max=0) Map<String,Object> arguments){}
    public record SelectRequest(@NotNull AgentType task,@NotBlank @Size(max=1000) String question){}
    @GetMapping public List<ToolSpec.Descriptor> catalog(@PathVariable UUID caseId,@RequestParam AgentType task,@RequestParam(required=false) String query){return admitted(()->tools.catalog(caseId,task,query));}
    @PostMapping("/read") public ToolExecutionPipeline.Result read(@PathVariable UUID caseId,@Valid @RequestBody ReadRequest request){return admitted(()->tools.read(caseId,request.task(),request.toolId(),request.version(),request.arguments()));}
    @PostMapping("/select-and-read") public ToolExecutionPipeline.Result select(@PathVariable UUID caseId,@Valid @RequestBody SelectRequest request){return admitted(()->tools.selectAndRead(caseId,request.task(),request.question()));}
    private static <T>T admitted(java.util.function.Supplier<T> action){try{return action.get();}catch(SecurityException ex){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Tool access denied.");}catch(IllegalArgumentException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Tool request invalid.");}}
}

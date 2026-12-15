package com.sakhtyar.intelligence.api;

import static com.sakhtyar.intelligence.api.IntelligenceDtos.*;
import com.sakhtyar.intelligence.application.*;
import jakarta.validation.Valid;
import java.util.Collection;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/intelligence")
public class IntelligenceController{
  private final ComponentRegistry registry;
  private final WorkflowExecutor executor;

  public IntelligenceController(ComponentRegistry registry,WorkflowExecutor executor){
    this.registry=registry;this.executor=executor;
  }

  @GetMapping("/components")
  public Collection<?> components(){return registry.descriptors();}

  @PostMapping("/workflows/execute")
  public ExecutionResponse execute(@Valid @RequestBody ExecuteWorkflowRequest r){
    // Product-automation receipts are server-owned. Legacy workflow contracts remain unchanged.
    if(r!=null && ((r.workflowId()!=null && r.workflowId().startsWith("sakhtyar.ai14.v1.")) ||
            (r.steps()!=null && r.steps().stream().anyMatch(s->s!=null && "ai14-market-freshness".equals(s.componentId())))))
      throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"AUTOMATION_RESERVED_WORKFLOW");
    return executor.execute(r);
  }
}

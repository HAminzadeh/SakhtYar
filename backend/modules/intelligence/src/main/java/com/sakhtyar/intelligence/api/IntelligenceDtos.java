package com.sakhtyar.intelligence.api;
import com.sakhtyar.intelligence.domain.WorkflowDefinition.Condition;
import com.sakhtyar.intelligence.domain.WorkflowDefinition.FailurePolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

public final class IntelligenceDtos{
  private IntelligenceDtos(){}
  public record StepRequest(
      @NotBlank String id,
      @NotBlank String componentId,
      List<String> dependsOn,
      Condition condition,
      String componentVersion,
      Integer timeoutSeconds,
      FailurePolicy failurePolicy
  ){
      public StepRequest(String id,String componentId,List<String> dependsOn){this(id,componentId,dependsOn,null,null,null,null);}
      public StepRequest(String id,String componentId,List<String> dependsOn,Condition condition,String version){this(id,componentId,dependsOn,condition,version,null,null);}
  }
  public record ExecuteWorkflowRequest(
      @NotBlank String workflowId,
      @NotBlank String version,
      @NotEmpty List<@Valid StepRequest> steps,
      String inputArtifactId,
      Map<String,Object> config
  ){}
  public record StepResult(
      String stepId,String componentId,String status,String outputArtifactId,
      Map<String,Object> metrics,String error
  ){}
  public record ExecutionResponse(
      String executionId,String workflowId,String version,String status,
      Instant startedAt,Instant completedAt,List<StepResult> steps
  ){}
}

package com.sakhtyar.bootstrap;

import com.sakhtyar.document.intelligence.DocumentIntelligenceJobService;
import com.sakhtyar.intelligence.domain.IntelligenceComponent;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Read-only workflow gate. No job creation, approval, data export or publication from workflow config. */
@Component
public class DocumentReviewWorkflowComponent implements IntelligenceComponent {
    private final DocumentIntelligenceJobService documents;
    public DocumentReviewWorkflowComponent(DocumentIntelligenceJobService documents){this.documents=documents;}
    @Override public ComponentDescriptor descriptor(){return new ComponentDescriptor("document-review-gate","1","CASE_DOCUMENT_ID_V1","DOCUMENT_REVIEW_DRAFT_ID_V1",false);}
    @Override public Set<String> requiredAuthorities(){return Set.of("AGENT_USE","DOCUMENT_READ");}
    @Override public ComponentResult execute(ComponentContext ctx){
        UUID document;
        try{document=UUID.fromString(ctx.inputArtifactId());}catch(RuntimeException ex){throw new IllegalArgumentException("DOCUMENT_ARTIFACT_ID_INVALID");}
        var state=documents.status(document);
        if(!state.enabled()||!state.supported()||state.job()==null)return new ComponentResult(null,Map.of("status","NEEDS_DOCUMENT_JOB"),Outcome.NEEDS_INPUT);
        var j=state.job();
        return switch(j.status()){
            case "ACCEPTED"->new ComponentResult(j.id().toString(),Map.of("status","REVIEWED_DRAFT_ONLY"),Outcome.COMPLETED);
            case "REVIEW_REQUIRED"->new ComponentResult(null,Map.of("status","HUMAN_REVIEW_REQUIRED"),Outcome.APPROVAL_REQUIRED);
            case "QUEUED","RUNNING"->new ComponentResult(null,Map.of("status","DOCUMENT_PENDING"),Outcome.PARTIAL);
            case "CANCELLED"->new ComponentResult(null,Map.of("status","DOCUMENT_CANCELLED"),Outcome.CANCELLED);
            default->new ComponentResult(null,Map.of("status","DOCUMENT_NOT_ACCEPTED"),Outcome.FAILED);
        };
    }
}

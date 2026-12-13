package com.sakhtyar.bootstrap;
import com.sakhtyar.document.intelligence.DocumentIntelligenceJobService;
import com.sakhtyar.intelligence.domain.IntelligenceComponent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class Ai08DocumentReviewWorkflowTest {
    private final DocumentIntelligenceJobService service=mock(DocumentIntelligenceJobService.class);
    private final DocumentReviewWorkflowComponent gate=new DocumentReviewWorkflowComponent(service);
    private final UUID doc=UUID.randomUUID(),id=UUID.randomUUID();
    private IntelligenceComponent.ComponentContext context(){return new IntelligenceComponent.ComponentContext("synthetic",doc.toString(),Map.of());}
    private void state(String state){when(service.status(doc)).thenReturn(new DocumentIntelligenceJobService.Status(true,true,new DocumentIntelligenceJobService.JobView(id,state,2,1,Instant.now(),null,null,"a".repeat(64),false)));}
    @Test void pendingHumanReviewBlocksWorkflow(){state("REVIEW_REQUIRED");assertEquals(IntelligenceComponent.Outcome.APPROVAL_REQUIRED,gate.execute(context()).outcome());}
    @Test void acceptedReturnsOnlyArtifactId(){state("ACCEPTED");var r=gate.execute(context());assertEquals(IntelligenceComponent.Outcome.COMPLETED,r.outcome());assertEquals(id.toString(),r.outputArtifactId());assertEquals(Map.of("status","REVIEWED_DRAFT_ONLY"),r.metrics());}
    @Test void noJobNeedsInput(){when(service.status(doc)).thenReturn(new DocumentIntelligenceJobService.Status(true,true,null));assertEquals(IntelligenceComponent.Outcome.NEEDS_INPUT,gate.execute(context()).outcome());}
    @Test void processingDoesNotReturnDraft(){state("RUNNING");var r=gate.execute(context());assertEquals(IntelligenceComponent.Outcome.PARTIAL,r.outcome());assertNull(r.outputArtifactId());}
}

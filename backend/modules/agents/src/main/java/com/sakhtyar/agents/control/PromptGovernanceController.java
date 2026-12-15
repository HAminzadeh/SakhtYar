package com.sakhtyar.agents.control;

import com.sakhtyar.agents.provider.AiPromptRegistryService;
import com.sakhtyar.audit.application.AuditService;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.sakhtyar.agents.control.RouteChangeRules.*;

/** Review immutable content hash and current production version under the same parent lock as the registry. */
@RestController
@RequestMapping("/api/v1/admin/ai/prompts/{promptId}/versions/{versionId}")
public class PromptGovernanceController {
    private final JdbcTemplate jdbc;private final AiPromptRegistryService registry;private final AuditService audit;
    private final Signer signer=new Signer(Clock.systemUTC());
    public PromptGovernanceController(JdbcTemplate jdbc,AiPromptRegistryService registry,AuditService audit){this.jdbc=jdbc;this.registry=registry;this.audit=audit;}
    public record Approval(String expectedHash,UUID expectedActiveId,boolean confirmed,Receipt receipt){}
    public record Metadata(UUID id,int version,String hash,String status,long reviewRevision){}
    public record Review(Metadata candidate,Metadata active,String action,Receipt receipt){}
    @GetMapping("/review") @Transactional(readOnly=true,timeout=5)
    public ResponseEntity<Review> preview(@PathVariable UUID promptId,@PathVariable UUID versionId,@RequestParam String action){
        var admission=ControlPlaneAdmission.capture();boolean publish=action(action);var candidate=read(promptId,versionId,false);var active=active(promptId);
        requireStatus(candidate,publish);admission.recheck();
        return noStore(new Review(candidate,active,action,signer.issueFor(admission.receiptSubject(),fields(promptId,candidate,active,action))));
    }
    @PostMapping("/stage") @Transactional(timeout=8)
    public ResponseEntity<Map<String,Object>> stage(@PathVariable UUID promptId,@PathVariable UUID versionId,@RequestBody Approval approval){return change(promptId,versionId,approval,false);}
    @PostMapping("/publish") @Transactional(timeout=8)
    public ResponseEntity<Map<String,Object>> publish(@PathVariable UUID promptId,@PathVariable UUID versionId,@RequestBody Approval approval){return change(promptId,versionId,approval,true);}
    private ResponseEntity<Map<String,Object>> change(UUID promptId,UUID versionId,Approval approval,boolean publish){
        var admission=ControlPlaneAdmission.capture();
        if(approval==null||!approval.confirmed()||approval.expectedHash()==null||!approval.expectedHash().matches("[0-9a-f]{64}"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"AI_PROMPT_REVIEW_REQUIRED");
        if(jdbc.queryForList("select id from ai_prompt where id=? for update",promptId).size()!=1)throw conflict();
        var active=active(promptId);var candidate=read(promptId,versionId,true);requireStatus(candidate,publish);
        String action=publish?"PUBLISH":"STAGE";
        if(!Objects.equals(approval.expectedActiveId(),active==null?null:active.id())||!approval.expectedHash().equals(candidate.hash())
                ||!signer.verifyFor(admission.receiptSubject(),fields(promptId,candidate,active,action),approval.receipt()))throw conflict();
        admission.recheck();if(!signer.consumeFor(admission.receiptSubject(),fields(promptId,candidate,active,action),approval.receipt()))throw conflict();
        if(publish)registry.publish(promptId,versionId);else registry.stage(promptId,versionId);
        String next=publish?"PRODUCTION":"STAGING";
        audit.record("AI_PROMPT",versionId,publish?"PROMPT_PUBLISH":"PROMPT_STAGE",Map.of("source","ai11-control","version",candidate.version(),"status",next));
        admission.recheck();return noStore(Map.of("versionId",versionId,"version",candidate.version(),"contentSha256",candidate.hash(),"lifecycleStatus",next));
    }
    private Metadata active(UUID promptId){var rows=jdbc.queryForList("select id,version_no,content_sha256,lifecycle_status,review_revision from ai_prompt_version where prompt_id=? and lifecycle_status='PRODUCTION'",promptId);if(rows.size()>1)throw conflict();return rows.isEmpty()?null:metadata(rows.getFirst());}
    private Metadata read(UUID promptId,UUID versionId,boolean lock){var rows=jdbc.queryForList("select id,version_no,content_sha256,lifecycle_status,review_revision from ai_prompt_version where id=? and prompt_id=?"+(lock?" for update":""),versionId,promptId);if(rows.size()!=1)throw conflict();return metadata(rows.getFirst());}
    private static Metadata metadata(Map<String,Object> row){if(!(row.get("content_sha256") instanceof String hash)||!hash.matches("[0-9a-f]{64}"))throw conflict();if(!(row.get("review_revision") instanceof Number rev)||rev.longValue()<1)throw conflict();return new Metadata((UUID)row.get("id"),((Number)row.get("version_no")).intValue(),hash,(String)row.get("lifecycle_status"),rev.longValue());}
    private static List<String> fields(UUID promptId,Metadata candidate,Metadata active,String action){return List.of("PROMPT",promptId.toString(),candidate.toString(),Objects.toString(active,"NONE"),action);}
    private static boolean action(String action){if("PUBLISH".equals(action))return true;if("STAGE".equals(action))return false;throw new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static void requireStatus(Metadata candidate,boolean publish){if(publish?!"STAGING".equals(candidate.status()):!("DRAFT".equals(candidate.status())||"ARCHIVED".equals(candidate.status())))throw conflict();}
    private static ResponseStatusException conflict(){return new ResponseStatusException(HttpStatus.CONFLICT,"AI_PROMPT_REVIEW_STALE");}
    private static <T> ResponseEntity<T> noStore(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
}

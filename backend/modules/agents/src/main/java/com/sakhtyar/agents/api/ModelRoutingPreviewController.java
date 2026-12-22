package com.sakhtyar.agents.api;
import com.sakhtyar.agents.provider.AiGateway;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Read-only extension to the existing AI admin API. Gateway performs explicit RBAC. */
@RestController
@RequestMapping("/api/v1/admin/ai")
public class ModelRoutingPreviewController {
    private final AiGateway gateway;
    public ModelRoutingPreviewController(AiGateway gateway){this.gateway=gateway;}
    @GetMapping("/routing/preview")
    public AiGateway.RoutingPreview preview(@RequestParam("agentCode") String agentCode,
            @RequestParam("estimatedInputTokens") long estimatedInputTokens){
        try { return gateway.preview(agentCode,estimatedInputTokens); }
        catch (SecurityException ex) { throw new ResponseStatusException(HttpStatus.FORBIDDEN,"AI_ADMIN_REQUIRED"); }
        catch (IllegalArgumentException ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"AI_INVALID_PREVIEW_REQUEST"); }
    }
}

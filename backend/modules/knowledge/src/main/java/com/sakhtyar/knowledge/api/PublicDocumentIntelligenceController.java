package com.sakhtyar.knowledge.api;

import com.sakhtyar.knowledge.application.PublicDocumentIntelligenceService;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/knowledge/admin/ai-import/public-documents")
public class PublicDocumentIntelligenceController {
    private final PublicDocumentIntelligenceService service;
    public PublicDocumentIntelligenceController(PublicDocumentIntelligenceService service){this.service=service;}
    public record Stage(String bundleSha256,boolean publicAttested){}
    private static <T> ResponseEntity<T> noStore(T v){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);}
    @GetMapping("/capability") public ResponseEntity<Map<String,Boolean>> capability(){return noStore(Map.of("enabled",service.enabled()));}
    @PostMapping(value="/jobs",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PublicDocumentIntelligenceService.View> submit(@RequestParam("file")MultipartFile file,@RequestParam String title,@RequestParam String reference,@RequestParam String category,@RequestParam boolean publicAttested){return noStore(service.submit(file,title,reference,category,publicAttested));}
    @GetMapping("/jobs/{id}") public ResponseEntity<PublicDocumentIntelligenceService.View> status(@PathVariable UUID id){return noStore(service.status(id));}
    @GetMapping("/jobs/{id}/preview") public ResponseEntity<PublicDocumentIntelligenceService.Preview> preview(@PathVariable UUID id){return noStore(service.preview(id));}
    @PostMapping("/jobs/{id}/cancel") public ResponseEntity<PublicDocumentIntelligenceService.View> cancel(@PathVariable UUID id){return noStore(service.cancel(id));}
    @PostMapping("/jobs/{id}/stage") public ResponseEntity<PublicDocumentIntelligenceService.View> stage(@PathVariable UUID id,@RequestBody Stage r){return noStore(service.stage(id,r.bundleSha256(),r.publicAttested()));}
}

package com.sakhtyar.document.intelligence;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/documents/{documentId}/intelligence")
public class DocumentIntelligenceController {
    private final DocumentIntelligenceJobService service;
    public DocumentIntelligenceController(DocumentIntelligenceJobService service){this.service=service;}
    public record Revision(Long revision) { }
    private static long revision(Revision r){if(r==null||r.revision()==null||r.revision()<0)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"Revision required.");return r.revision();}
    private static <T> ResponseEntity<T> noStore(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    @GetMapping public ResponseEntity<DocumentIntelligenceJobService.Status> status(@PathVariable UUID documentId){return noStore(service.status(documentId));}
    @PostMapping("/jobs") public ResponseEntity<DocumentIntelligenceJobService.JobView> start(@PathVariable UUID documentId){return noStore(service.start(documentId));}
    @PostMapping("/jobs/{jobId}/resume") public ResponseEntity<DocumentIntelligenceJobService.JobView> resume(@PathVariable UUID documentId,@PathVariable UUID jobId,@RequestBody Revision r){return noStore(service.resume(documentId,jobId,revision(r)));}
    @PostMapping("/jobs/{jobId}/cancel") public ResponseEntity<DocumentIntelligenceJobService.JobView> cancel(@PathVariable UUID documentId,@PathVariable UUID jobId,@RequestBody Revision r){return noStore(service.cancel(documentId,jobId,revision(r)));}
    @GetMapping("/jobs/{jobId}/draft") public ResponseEntity<DocumentIntelligenceJobService.Draft> draft(@PathVariable UUID documentId,@PathVariable UUID jobId){return noStore(service.draft(documentId,jobId));}
    @PostMapping("/jobs/{jobId}/review") public ResponseEntity<DocumentIntelligenceJobService.JobView> review(@PathVariable UUID documentId,@PathVariable UUID jobId,@RequestBody DocumentIntelligenceJobService.Review r){return noStore(service.review(documentId,jobId,r));}
}

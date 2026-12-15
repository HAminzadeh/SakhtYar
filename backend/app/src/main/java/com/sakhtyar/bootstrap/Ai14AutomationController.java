package com.sakhtyar.bootstrap;

import static com.sakhtyar.bootstrap.Ai14AutomationPolicy.*;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/intelligence/automation")
public class Ai14AutomationController {
    private final Ai14AutomationService service;
    public Ai14AutomationController(Ai14AutomationService service){this.service=service;}
    private static <T> ResponseEntity<T> noStore(T result){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);}
    @GetMapping("/catalog") public ResponseEntity<Ai14AutomationService.Catalog> catalog(){return noStore(service.catalog());}
    @PostMapping("/preview") public ResponseEntity<Ai14AutomationService.Preview> preview(@RequestBody Target t){return noStore(service.preview(t));}
    @PostMapping("/schedule-preview") public ResponseEntity<SchedulePreview> schedule(@RequestBody ScheduleRequest r){return noStore(service.schedulePreview(r));}
    @PostMapping("/run") public ResponseEntity<Ai14AutomationService.RunView> run(@RequestBody Trigger r){return noStore(service.run(r));}
    @PostMapping("/history") public ResponseEntity<List<Ai14AutomationService.RunView>> history(@RequestBody Target t){return noStore(service.history(t));}
}

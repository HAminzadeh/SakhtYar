package com.sakhtyar.bootstrap;

import static com.sakhtyar.bootstrap.AutomationPolicy.*;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/intelligence/automation")
public class AutomationController {
    private final AutomationService service;
    public AutomationController(AutomationService service){this.service=service;}
    private static <T> ResponseEntity<T> noStore(T result){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);}
    @GetMapping("/catalog") public ResponseEntity<AutomationService.Catalog> catalog(){return noStore(service.catalog());}
    @PostMapping("/preview") public ResponseEntity<AutomationService.Preview> preview(@RequestBody Target t){return noStore(service.preview(t));}
    @PostMapping("/schedule-preview") public ResponseEntity<SchedulePreview> schedule(@RequestBody ScheduleRequest r){return noStore(service.schedulePreview(r));}
    @PostMapping("/run") public ResponseEntity<AutomationService.RunView> run(@RequestBody Trigger r){return noStore(service.run(r));}
    @PostMapping("/history") public ResponseEntity<List<AutomationService.RunView>> history(@RequestBody Target t){return noStore(service.history(t));}
}

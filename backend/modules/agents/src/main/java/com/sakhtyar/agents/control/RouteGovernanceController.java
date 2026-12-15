package com.sakhtyar.agents.control;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.sakhtyar.agents.control.RouteGovernanceService.*;

/** Retains the existing route write URL; unreviewed legacy payloads fail closed. */
@RestController
@RequestMapping("/api/v1/admin/ai/routes")
public class RouteGovernanceController {
    private final RouteGovernanceService service;
    public RouteGovernanceController(RouteGovernanceService service){this.service=service;}
    @PostMapping("/preview") public ResponseEntity<Preview> preview(@RequestBody Change request){
        if(request==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(request.expected(),request.config()));
    }
    @PostMapping public ResponseEntity<Result> apply(@RequestBody Change request){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.apply(request));
    }
}

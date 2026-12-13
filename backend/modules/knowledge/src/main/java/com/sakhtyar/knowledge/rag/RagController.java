package com.sakhtyar.knowledge.rag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Existing /knowledge/admin security matcher plus service-layer defense in depth. */
@RestController
@RequestMapping("/api/v1/knowledge/admin/rag")
public class RagController {
    private final RagService service;
    public RagController(RagService service){this.service=service;}
    @GetMapping("/status") public RagService.Status status(){return service.status();}
    @PostMapping("/search") public RagService.SearchResponse search(@RequestBody RagRequest request){return service.search(request);}
}

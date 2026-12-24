package com.sakhtyar.quality;
import com.sakhtyar.config.GraphConnectivity;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
@RestController
@ConditionalOnProperty(name="app.ukg.database-observation.enabled", havingValue="true")
public class GraphObservationController {
 private final GraphConnectivity graph;
 public GraphObservationController(GraphConnectivity graph) { this.graph=graph; }
 @GetMapping("/api/v1/admin/quality/ukg-graph-observation")
 public Map<String,String> observe(Authentication auth) {
   if (!KnowledgeDatabaseAdminController.permitted(auth)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Database observation denied");
   return Map.of("state",graph.status());
 }
}

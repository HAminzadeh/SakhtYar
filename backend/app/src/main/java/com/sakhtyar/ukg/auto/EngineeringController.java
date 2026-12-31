package com.sakhtyar.ukg.auto;

import java.util.*;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import static com.sakhtyar.ukg.auto.EngineeringAccess.Capability.*;

@RestController
@RequestMapping("/api/v1/admin/operations/engineering")
@Profile("(local | development | dev) & !production & !prod & !server & !test")
public final class EngineeringController {
    private final AutoSyncLifecycle lifecycle;private final EngineeringRequestGuard guard;private final EngineeringAgentTools tools;
    public EngineeringController(AutoSyncLifecycle lifecycle,EngineeringRequestGuard guard,EngineeringAgentTools tools){this.lifecycle=lifecycle;this.guard=guard;this.tools=tools;}
    private <T> ResponseEntity<T> read(String op,Supplier<T> fn){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(guard.run(READ,"local",op,fn));}
    @GetMapping("/status") public ResponseEntity<AutoSyncLifecycle.Dashboard> status(){return read("STATUS",lifecycle::dashboard);}
    @GetMapping("/snapshots") public ResponseEntity<EngineeringReadModel.State> snapshots(){return read("SNAPSHOTS",()->lifecycle.readModel().state());}
    @GetMapping("/facts") public ResponseEntity<EngineeringReadModel.Page> facts(@RequestParam String snapshot,
        @RequestParam(defaultValue="ALL") EngineeringReadModel.Category category,@RequestParam(required=false) String hash,
        @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="50") int size){
        return read("FACTS",()->lifecycle.readModel().search(snapshot,category,hash,offset,size));
    }
    @GetMapping("/evidence") public ResponseEntity<EngineeringReadModel.Page> evidence(@RequestParam String snapshot,@RequestParam String id){
        return read("EVIDENCE",()->lifecycle.readModel().evidence(snapshot,id));
    }
    @GetMapping("/diff") public ResponseEntity<EngineeringReadModel.ChangePage> diff(@RequestParam String before,@RequestParam String after,
        @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="50") int size){
        return read("DIFF",()->lifecycle.readModel().diff(before,after,offset,size));
    }
    @GetMapping("/impact") public ResponseEntity<EngineeringReadModel.Impact> impact(@RequestParam String snapshot,@RequestParam String id,
        @RequestParam(defaultValue="2") int depth,@RequestParam(defaultValue="100") int limit){
        return read("IMPACT",()->lifecycle.readModel().impact(snapshot,id,depth,limit));
    }
    @GetMapping("/agent/context") public ResponseEntity<EngineeringAgentTools.Context> context(@RequestParam String scope,@RequestParam String snapshot,
        @RequestParam String id,@RequestParam(defaultValue="2") int depth,@RequestParam(defaultValue="100") int limit){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tools.execute(new EngineeringAgentTools.Input(scope,snapshot,id,depth,limit)));
    }
    @PostMapping("/retry") public ResponseEntity<Map<String,Object>> retry(){
        boolean queued=guard.run(RETRY,"local","RETRY",lifecycle::retry);
        return ResponseEntity.status(queued?HttpStatus.ACCEPTED:HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
            .body(Map.of("queued",queued,"code",queued?"QUEUED":"BUSY_OR_DISABLED","publicationAllowed",false));
    }
    @ExceptionHandler(EngineeringReadModel.Fault.class)
    public ResponseEntity<Map<String,String>> fault(EngineeringReadModel.Fault f){
        var status=switch(f.code){
            case "ACCESS_DENIED" -> HttpStatus.FORBIDDEN;
            case "QUERY_BUSY" -> HttpStatus.TOO_MANY_REQUESTS;
            case "QUERY_TIMEOUT" -> HttpStatus.SERVICE_UNAVAILABLE;
            case "SNAPSHOT_NOT_AVAILABLE","FACT_NOT_AVAILABLE" -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code",f.code,"schema",EngineeringReadModel.SCHEMA));
    }
    @ExceptionHandler({org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,org.springframework.web.bind.MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String,String>> invalid(Exception ignored){return fault(new EngineeringReadModel.Fault("INVALID_INPUT"));}
}

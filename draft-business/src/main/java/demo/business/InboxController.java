package demo.business;

import demo.api.ReviewInbox;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.slf4j.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/reviews")
public class InboxController {
    private static final Logger log = LoggerFactory.getLogger(InboxController.class);
    @DubboReference(check=false, retries=0, timeout=5000)
    private ReviewInbox inbox;
    private final TrustApplications forms;

    private final TrustController transfers;

    InboxController(TrustApplications forms, TrustController transfers) {
        this.forms = forms;
        this.transfers = transfers;
    }

    record Decision(String action, String opinion) {}

    @PostMapping("/tasks/{taskId}/decision")
    ResponseEntity<?> decide(@RequestHeader("X-Demo-User") String user, @PathVariable String taskId,
                             @RequestBody Decision input) {
        Owner owner = scope(user);
        if (!taskId.matches("[0-9]{1,64}") || input.action()==null
                || !Set.of("APPROVE","REJECT","RETURN").contains(input.action())
                || input.opinion()==null || input.opinion().isBlank() || input.opinion().length()>500)
            throw new ResponseStatusException(BAD_REQUEST);
        var app = forms.decide(owner,user,taskId,input.action(),input.opinion().strip());
        return transfers.advance(owner,app);
    }

    private Owner scope(String user) {
        return switch (user) {
            case "reviewer-901-90101" -> new Owner(901,90101);
            case "reviewer-1-101" -> new Owner(1,101);
            case "reviewer-2-101" -> new Owner(2,101);
            case "reviewer-1-102" -> new Owner(1,102);
            default -> throw new ResponseStatusException(FORBIDDEN);
        };
    }

    @GetMapping("/{box:todo|done}")
    ResponseEntity<?> list(@RequestHeader("X-Demo-User") String user, @PathVariable String box,
                            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size) {
        Owner owner = scope(user);
        if (page<1 || page>10000 || size<1 || size>100) throw new ResponseStatusException(BAD_REQUEST);
        String trace = UUID.randomUUID().toString();
        var rows = inbox.tasks(owner.tenant(),owner.enterprise(),user,"done".equals(box),(page-1)*size,size+1,trace);
        log.info("traceId={} box={} page={}",trace,box,page);
        return ResponseEntity.ok().header("X-Trace-Id",trace).body(Map.of(
                "page",page,"size",size,"hasMore",rows.size()>size,"items",rows.stream().limit(size).toList()));
    }

    @GetMapping("/tasks/{taskId}")
    ResponseEntity<?> detail(@RequestHeader("X-Demo-User") String user, @PathVariable String taskId) {
        Owner owner = scope(user);
        String trace = UUID.randomUUID().toString();
        var app = forms.byTask(owner,user,taskId);
        var trail = inbox.timeline(owner.tenant(),owner.enterprise(),user,app.applyNo(),app.instanceId(),taskId,trace);
        if (trail.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        log.info("traceId={} taskId={} applyNo={}",trace,taskId,app.applyNo());
        return ResponseEntity.ok().header("X-Trace-Id",trace).body(Map.of("application",app,"timeline",trail));
    }

    @ExceptionHandler(RpcException.class)
    ResponseEntity<?> unavailable(RpcException error) {
        log.error("Workflow query failed",error);
        return ResponseEntity.status(SERVICE_UNAVAILABLE).body(Map.of("status","WORKFLOW_UNAVAILABLE"));
    }
}
package demo.business;

import demo.api.ReviewLab;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.slf4j.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/lab/reviews/{ref}")
@ConditionalOnProperty(name="review.lab.enabled",havingValue="true")
class ReviewLabController {
    private static final Logger log = LoggerFactory.getLogger(ReviewLabController.class);
    @DubboReference(check=false, retries=0, timeout=5000)
    private ReviewLab lab;

    @GetMapping
    ResponseEntity<?> get(@PathVariable String ref) { return call(ref,"GET"); }

    @PostMapping("/{action:START|APPROVE|REJECT|RETURN}")
    ResponseEntity<?> post(@PathVariable String ref,@PathVariable String action) { return call(ref,action); }

    private ResponseEntity<?> call(String ref, String action) {
        String trace = UUID.randomUUID().toString();
        Map<String,String> result;
        try {
            result = lab.execute(ref,action,trace);
        } catch (RpcException e) {
            log.error("traceId={} workflow RPC failed",trace,e);
            result = Map.of("status","WORKFLOW_UNAVAILABLE");
        }
        int code = switch (result.get("status")) {
            case "INVALID" -> 400;
            case "NOT_FOUND" -> 404;
            case "CONFLICT" -> 409;
            case "PENDING","FINISHED" -> 200;
            default -> 503;
        };
        log.info("traceId={} action={} http={}",trace,action,code);
        return ResponseEntity.status(code).header("X-Trace-Id",trace).body(result);
    }
}
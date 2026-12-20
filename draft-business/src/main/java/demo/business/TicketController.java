package demo.business;

import demo.api.Inventory;
import java.util.UUID;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class TicketController {
    private static final Logger log = LoggerFactory.getLogger(TicketController.class);

    @DubboReference(url="${inventory.url}", retries=0, timeout=2000, check=false)
    private Inventory inventory;

    private final QueryPolicy policy;

    TicketController(QueryPolicy policy) {
        this.policy = policy;
    }

    record Result(String ticket, String status, String traceId) {}

    // Local fixtures only. Replace with the verified principal when login is integrated.
    private record Owner(long tenant, long enterprise) {}

    @GetMapping("/api/tickets/{ticket}")
    public ResponseEntity<Result> query(@PathVariable String ticket,
            @RequestHeader(name="X-Demo-User", defaultValue="alice") String user) {
        String traceId = UUID.randomUUID().toString();
        Owner owner = switch (user) {
            case "alice" -> new Owner(1, 101);
            case "bob" -> new Owner(2, 101);
            case "carol" -> new Owner(1, 102);
            default -> null;
        };
        if (owner == null) {
            return ResponseEntity.status(403).body(new Result(null, "UNKNOWN_USER", traceId));
        }
        if (!ticket.matches("DEMO[0-9]{3}")) {
            return ResponseEntity.badRequest().body(new Result(null, "INVALID_TICKET", traceId));
        }
        if (!policy.enabled()) {
            log.info("traceId={} query paused", traceId);
            return ResponseEntity.status(503).body(new Result(ticket, "QUERY_PAUSED", traceId));
        }
        try {
            String status = inventory.status(owner.tenant(), owner.enterprise(), ticket, traceId);
            log.info("traceId={} ticket={} status={}", traceId, ticket, status);
            return ResponseEntity.status("NOT_FOUND".equals(status) ? 404 : 200)
                    .body(new Result(ticket, status, traceId));
        } catch (RpcException e) {
            log.error("traceId={} inventory unavailable", traceId, e);
            return ResponseEntity.status(503).body(new Result(ticket, "STORE_UNAVAILABLE", traceId));
        }
    }
}


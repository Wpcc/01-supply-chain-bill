package demo.business;

import demo.api.TrustCommands;
import demo.api.TrustInventory;
import demo.business.TrustReturns.Order;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.slf4j.*;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/trust/returns")
public class ReturnController {
    private static final Logger log=LoggerFactory.getLogger(ReturnController.class);
    private static final String TRUSTEE="trustee-demo";
    private static final Owner RECEIVER=Owner.of("trust-demo");
    private final TrustReturns orders;

    @DubboReference(check=false,retries=0,timeout=5000)
    private TrustCommands commands;
    @DubboReference(url="${inventory.url}",check=false,retries=0,timeout=5000)
    private TrustInventory inventory;

    ReturnController(TrustReturns orders) { this.orders=orders; }

    private Owner scope(String user) {
        if (TRUSTEE.equals(user)) return RECEIVER;
        var owner=Owner.of(user);
        if (owner==null) throw new ResponseStatusException(FORBIDDEN);
        return owner;
    }

    record Offer(String requestId,UUID applyNo,String ticket) {}
    record Decision(String action,String opinion) {}

    @PostMapping
    Order offer(@RequestHeader("X-Demo-User") String user,@RequestBody Offer input) {
        if (!TRUSTEE.equals(user)) throw new ResponseStatusException(FORBIDDEN);
        if (input.requestId()==null || !input.requestId().matches("[A-Z0-9_-]{1,48}") || input.applyNo()==null
                || input.ticket()==null || !input.ticket().matches("DEMO[0-9]{3}"))
            throw new ResponseStatusException(BAD_REQUEST);
        var order=orders.offer(RECEIVER,input.requestId(),input.applyNo().toString(),input.ticket());
        log.info("returnNo={} applyNo={} ticket={} status={}",order.returnNo(),input.applyNo(),input.ticket(),order.status());
        return order;
    }

    @GetMapping
    List<Order> list(@RequestHeader("X-Demo-User") String user,@RequestParam(defaultValue="true") boolean pending,
                     @RequestParam(defaultValue="1") int page) {
        if (page<1 || page>10000) throw new ResponseStatusException(BAD_REQUEST);
        return orders.list(scope(user),pending,(page-1)*20);
    }

    @GetMapping("/{no}")
    Order detail(@RequestHeader("X-Demo-User") String user,@PathVariable UUID no) {
        return orders.get(scope(user),no.toString());
    }

    @PostMapping("/{no}/decision")
    ResponseEntity<Order> decide(@RequestHeader("X-Demo-User") String user,@PathVariable UUID no,
                                 @RequestBody Decision input) {
        if (TRUSTEE.equals(user)) throw new ResponseStatusException(FORBIDDEN);
        var owner=scope(user);
        if (input.action()==null || !Set.of("SIGN","REJECT").contains(input.action())
                || input.opinion()==null || input.opinion().isBlank() || input.opinion().length()>500)
            throw new ResponseStatusException(BAD_REQUEST);
        return advance(owner,orders.decide(owner,no.toString(),"SIGN".equals(input.action()),input.opinion().strip()));
    }

    private ResponseEntity<Order> advance(Owner owner,Order order) {
        String trace=UUID.randomUUID().toString();
        if (order.processing()) {
            boolean sign="SIGNING".equals(order.status());
            String decision=sign ? "SIGN" : "REJECT";
            try {
                String ack=commands.respond(owner.tenant(),owner.enterprise(),order.applyNo(),order.commandNo(),
                        order.returnNo(),decision,trace);
                if (!decision.equals(ack)) throw new IllegalStateException("Return not acknowledged");
                if (sign && !"RECEIVED".equals(inventory.receive(owner.tenant(),owner.enterprise(),order.applyNo(),
                        order.ticket(),order.commandNo(),order.returnNo(),trace)))
                    throw new IllegalStateException("Receipt not posted");
                orders.update(order,sign ? "SIGNED" : "REJECTED");
            } catch (RuntimeException e) {
                log.warn("traceId={} returnNo={} awaiting retry",trace,order.returnNo(),e);
                orders.update(order,order.status());
            }
        }
        var current=orders.get(owner,order.returnNo());
        log.info("traceId={} returnNo={} status={}",trace,current.returnNo(),current.status());
        return ResponseEntity.status(current.processing() ? ACCEPTED : OK).header("X-Trace-Id",trace).body(current);
    }

    @Scheduled(fixedDelay=15000,initialDelay=15000)
    public void retry() {
        for (var order : orders.pending(RECEIVER)) {
            try { advance(RECEIVER,order); }
            catch (RuntimeException e) { log.error("returnNo={} retry failed",order.returnNo(),e); }
        }
    }
}

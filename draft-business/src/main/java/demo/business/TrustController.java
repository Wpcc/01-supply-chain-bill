package demo.business;

import demo.api.TrustInventory;
import demo.business.TrustApplications.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.slf4j.*;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/trust/transfers")
public class TrustController {
    private static final Logger log = LoggerFactory.getLogger(TrustController.class);
    private final TrustApplications forms;

    @DubboReference(url="${inventory.url}", retries=0, timeout=5000, check=false)
    private TrustInventory inventory;

    TrustController(TrustApplications forms) { this.forms = forms; }

    private Owner owner(String user) {
        Owner owner = Owner.of(user);
        if (owner == null) throw new ResponseStatusException(FORBIDDEN);
        return owner;
    }

    @PostMapping
    ResponseEntity<Application> submit(@RequestHeader("X-Demo-User") String user, @RequestBody Form f) {
        Owner owner = owner(user);
        if (f.requestId()==null || !f.requestId().matches("[A-Z0-9_-]{1,48}") || f.businessDate()==null
                || f.trustee()==null || f.trustee().isBlank() || f.trustee().length()>80
                || f.tickets()==null || f.tickets().isEmpty() || f.tickets().size()>20
                || f.tickets().stream().anyMatch(t -> t==null || !t.matches("DEMO[0-9]{3}"))
                || new HashSet<>(f.tickets()).size()!=f.tickets().size()) throw new ResponseStatusException(BAD_REQUEST);
        var form = new Form(f.requestId(),f.trustee().trim(),f.businessDate(),f.tickets().stream().sorted().toList());
        return advance(owner,forms.create(owner,form));
    }

    @GetMapping("/{no}")
    Application detail(@RequestHeader("X-Demo-User") String user, @PathVariable String no) {
        return forms.get(owner(user),no);
    }

    @PostMapping("/{no}/withdraw")
    ResponseEntity<Application> withdraw(@RequestHeader("X-Demo-User") String user, @PathVariable String no) {
        Owner owner = owner(user);
        return advance(owner,forms.withdraw(owner,no));
    }

    private ResponseEntity<Application> advance(Owner owner, Application app) {
        String trace = UUID.randomUUID().toString();
        if ("LOCKING".equals(app.status()) || "RELEASING".equals(app.status())) {
            try {
                var reply = inventory.process(owner.tenant(),owner.enterprise(),app.applyNo(),
                        app.businessDate().toString(),new ArrayList<>(app.tickets()),"RELEASING".equals(app.status()),trace);
                forms.finish(app,reply);
            } catch (RuntimeException e) {
                log.error("traceId={} applyNo={} awaiting reconciliation",trace,app.applyNo(),e);
                forms.defer(app);
            }
        }
        var current = forms.get(owner,app.applyNo());
        log.info("traceId={} applyNo={} status={}",trace,current.applyNo(),current.status());
        int code = switch (current.status()) {
            case "LOCKING","RELEASING" -> 202;
            case "FAILED" -> 409;
            default -> 200;
        };
        return ResponseEntity.status(code).header("X-Trace-Id",trace).body(current);
    }

    @Scheduled(fixedDelay=15000, initialDelay=15000)
    public void reconcile() {
        for (var item : forms.pending()) {
            try { advance(item.owner(),forms.get(item.owner(),item.no())); }
            catch (RuntimeException e) { log.error("applyNo={} retry failed",item.no(),e); }
        }
    }
}
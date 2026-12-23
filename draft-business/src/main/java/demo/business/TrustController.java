package demo.business;

import demo.api.TrustInventory;
import demo.api.TrustReview;
import demo.api.TrustCommands;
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

    @DubboReference(retries=0, timeout=5000, check=false)
    private TrustReview reviews;

    @DubboReference(retries=0, timeout=5000, check=false)
    private TrustCommands commands;

    TrustController(TrustApplications forms) { this.forms = forms; }

    private Owner owner(String user) {
        Owner owner = Owner.of(user);
        if (owner == null) throw new ResponseStatusException(FORBIDDEN);
        return owner;
    }

    record Preview(java.time.LocalDate businessDate, List<String> tickets) {
        List<String> validatedTickets() {
            if (businessDate==null || tickets==null || tickets.isEmpty() || tickets.size()>20
                    || tickets.stream().anyMatch(t -> t==null || !t.matches("DEMO[0-9]{3}"))
                    || new HashSet<>(tickets).size()!=tickets.size()) throw new ResponseStatusException(BAD_REQUEST);
            return tickets.stream().sorted().toList();
        }
    }

    record Check(String status, String reason, String traceId) {}

    @PostMapping("/precheck")
    ResponseEntity<Check> preview(@RequestHeader("X-Demo-User") String user, @RequestBody Preview input) {
        return check(owner(user),input.businessDate(),input.validatedTickets());
    }

    private ResponseEntity<Check> check(Owner owner, java.time.LocalDate date, List<String> tickets) {
        String trace = UUID.randomUUID().toString();
        String result;
        try {
            result = inventory.preCheck(owner.tenant(),owner.enterprise(),date.toString(),new ArrayList<>(tickets),trace);
        } catch (RuntimeException e) {
            log.error("traceId={} trust precheck unavailable",trace,e);
            result = null;
        }
        var response = ResponseEntity.status(result == null ? SERVICE_UNAVAILABLE : "OK".equals(result) ? OK : CONFLICT)
                .header("X-Trace-Id",trace);
        if (result == null) return response.body(new Check("UNAVAILABLE","STORE_UNAVAILABLE",trace));
        if ("OK".equals(result)) return response.body(new Check("OK",null,trace));
        return response.body(new Check("REJECTED",result,trace));
    }

    @PostMapping
    ResponseEntity<?> submit(@RequestHeader("X-Demo-User") String user, @RequestBody Form f) {
        Owner owner = owner(user);
        if (f.requestId()==null || !f.requestId().matches("[A-Z0-9_-]{1,48}")
                || f.trustee()==null || f.trustee().isBlank() || f.trustee().length()>80)
            throw new ResponseStatusException(BAD_REQUEST);
        var form = new Form(f.requestId(),f.trustee().trim(),f.businessDate(),
                new Preview(f.businessDate(),f.tickets()).validatedTickets());
        var existing = forms.findExisting(owner,form);
        if (existing.isPresent()) return advance(owner,existing.get());
        var verdict = check(owner,form.businessDate(),form.tickets());
        if (!verdict.getStatusCode().is2xxSuccessful()) {
            // A concurrent submit may have locked the tickets for this same request.
            existing = forms.findExisting(owner,form);
            if (existing.isPresent()) return advance(owner,existing.get());
            return verdict;
        }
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

    private void completeReview(Owner owner, Application app, String trace) {
        String end = reviews.decide(owner.tenant(),owner.enterprise(),app.applyNo(),app.instanceId(),
                app.taskId(),app.reviewer(),app.action(),trace);
        String status = switch (app.action()) {
            case "APPROVE" -> "PENDING_COMMAND";
            case "REJECT" -> "REJECTED";
            case "RETURN" -> "RETURNED";
            default -> throw new IllegalStateException("Invalid decision");
        };
        if (!("PENDING_COMMAND".equals(status) ? "approved" : status.toLowerCase(Locale.ROOT)).equals(end))
            throw new IllegalStateException("Unexpected review outcome");
        if (!"PENDING_COMMAND".equals(status)) {
            var reply = inventory.process(owner.tenant(),owner.enterprise(),app.applyNo(),
                    app.businessDate().toString(),new ArrayList<>(app.tickets()),true,trace);
            if (!"RELEASED".equals(reply.get("result"))) throw new IllegalStateException("Release pending");
        }
        forms.reviewed(app,status);
    }

    private void prepareCommands(Owner owner, Application app, String trace) {
        if (!"APPROVE".equals(app.action())) throw new IllegalStateException("Missing approval");
        Map<String,String> amounts = new HashMap<>();
        for (var item : app.details()) amounts.put(item.ticket(),item.amount().toPlainString());
        var rows = commands.prepare(owner.tenant(),owner.enterprise(),app.applyNo(),amounts,trace);
        var ids = new HashSet<String>();
        for (var row : rows) {
            if (!row.get("amount").equals(amounts.remove(row.get("ticket")))
                    || !ids.add(UUID.fromString(row.get("commandNo")).toString()))
                throw new IllegalStateException("Invalid command response");
        }
        if (!amounts.isEmpty() || ids.isEmpty()) throw new IllegalStateException("Incomplete command batch");
        forms.commandsReady(app.applyNo());
    }

    ResponseEntity<Application> advance(Owner owner, Application app) {
        String trace = UUID.randomUUID().toString();
        try {
            if ("DECIDING".equals(app.status())) {
                completeReview(owner,app,trace);
                app = forms.get(owner,app.applyNo());
            }
            if ("PENDING_COMMAND".equals(app.status())) {
                prepareCommands(owner,app,trace);
            }
            boolean release = "RELEASING".equals(app.status());
            if (release && app.instanceId()!=null) {
                reviews.cancel(owner.tenant(),owner.enterprise(),app.applyNo(),app.instanceId(),trace);
            }
            if (release || "LOCKING".equals(app.status())) {
                var reply = inventory.process(owner.tenant(),owner.enterprise(),app.applyNo(),
                        app.businessDate().toString(),new ArrayList<>(app.tickets()),release,trace);
                forms.finish(app,reply);
                app = forms.get(owner,app.applyNo());
            }
            if ("STARTING_REVIEW".equals(app.status())) {
                forms.attach(app,reviews.start(owner.tenant(),owner.enterprise(),app.applyNo(),trace));
            }
        } catch (RuntimeException e) {
            log.error("traceId={} applyNo={} awaiting reconciliation",trace,app.applyNo(),e);
            forms.defer(app);
        }
        var current = forms.get(owner,app.applyNo());
        log.info("traceId={} applyNo={} status={}",trace,current.applyNo(),current.status());
        int code = switch (current.status()) {
            case "LOCKING","STARTING_REVIEW","RELEASING","DECIDING","PENDING_COMMAND" -> 202;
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

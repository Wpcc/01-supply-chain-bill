package demo.business;

import demo.api.TrustCommands;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.slf4j.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/trust/transfers")
public class CommandController {
    private static final Logger log = LoggerFactory.getLogger(CommandController.class);
    private final TrustApplications forms;

    @DubboReference(check=false, retries=0, timeout=5000)
    private TrustCommands commands;

    CommandController(TrustApplications forms) { this.forms = forms; }

    @GetMapping("/{no}/commands")
    ResponseEntity<?> list(@RequestHeader("X-Demo-User") String user, @PathVariable UUID no) {
        Owner owner = Owner.of(user);
        if (owner == null) throw new ResponseStatusException(FORBIDDEN);
        var app = forms.get(owner,no.toString());
        String trace = UUID.randomUUID().toString();
        try {
            var items = commands.list(owner.tenant(),owner.enterprise(),app.applyNo(),trace);
            log.info("traceId={} applyNo={} commands={}",trace,no,items.size());
            return ResponseEntity.ok().header("X-Trace-Id",trace).body(Map.of(
                    "applyNo",no,"status",app.status(),"items",items,"traceId",trace));
        } catch (RuntimeException e) {
            log.error("traceId={} applyNo={} command query failed",trace,no,e);
            return ResponseEntity.status(SERVICE_UNAVAILABLE).header("X-Trace-Id",trace)
                    .body(Map.of("status","COMMAND_UNAVAILABLE","traceId",trace));
        }
    }
}

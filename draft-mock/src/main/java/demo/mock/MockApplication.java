package demo.mock;

import java.util.UUID;
import org.slf4j.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@SpringBootApplication
@RestController
public class MockApplication {
    private static final Logger log = LoggerFactory.getLogger(MockApplication.class);
    private final JdbcTemplate db;

    public static void main(String[] args) { SpringApplication.run(MockApplication.class,args); }
    public MockApplication(JdbcTemplate db) { this.db = db; }

    record Transfer(String requestId, String billNo, String amountFen) {}
    record Ack(String requestId, String acceptanceNo, String status) {}

    @PostMapping("/mock/v1/transfers")
    @ResponseStatus(ACCEPTED)
    @Transactional
    public Ack accept(@RequestHeader("X-Trace-Id") UUID trace, @RequestBody Transfer input) {
        if (input.requestId()==null || !input.requestId().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                || input.billNo()==null || !input.billNo().matches("DEMO[0-9]{3}")
                || input.amountFen()==null || !input.amountFen().matches("[1-9][0-9]{0,19}"))
            throw new ResponseStatusException(BAD_REQUEST);
        db.update("""
                INSERT INTO exchange_acceptance(command_no,acceptance_no,ticket_no,amount_fen)
                VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE command_no=command_no
                """,input.requestId(),UUID.randomUUID().toString(),input.billNo(),input.amountFen());
        var ids = db.queryForList("""
                SELECT acceptance_no FROM exchange_acceptance
                WHERE command_no=? AND ticket_no=? AND amount_fen=?
                """,String.class,input.requestId(),input.billNo(),new java.math.BigDecimal(input.amountFen()));
        if (ids.isEmpty()) throw new ResponseStatusException(CONFLICT);
        log.info("traceId={} commandNo={} acceptanceNo={}",trace,input.requestId(),ids.get(0));
        return new Ack(input.requestId(),ids.get(0),"ACCEPTED");
    }
}

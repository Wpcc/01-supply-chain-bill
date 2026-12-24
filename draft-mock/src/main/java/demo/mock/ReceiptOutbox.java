package demo.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@EnableScheduling
public class ReceiptOutbox {
    private static final Logger log = LoggerFactory.getLogger(ReceiptOutbox.class);
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final URI callback;
    private final String token;
    private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(1)).build();

    public ReceiptOutbox(JdbcTemplate db, ObjectMapper json, @Value("${RECEIPT_PORT:18091}") int port,
                         @Value("${DEMO_RECEIPT_TOKEN}") String token) {
        this.db=db;
        this.json=json;
        this.token=token;
        callback=URI.create("http://127.0.0.1:"+port+"/exchange/v1/receipts");
    }

    @PostMapping("/mock/v1/transfers/{commandNo}/returns/{returnNo}/{decision}")
    @Transactional
    public Map<String,String> respond(@PathVariable UUID commandNo,@PathVariable UUID returnNo,
            @PathVariable String decision,@RequestHeader("X-Trace-Id") UUID trace,
            @RequestHeader(value="X-Demo-Token",defaultValue="") String supplied) {
        if (token.isBlank() || !token.equals(supplied)) throw new ResponseStatusException(FORBIDDEN);
        if (!Set.of("SIGN","REJECT").contains(decision)) throw new ResponseStatusException(BAD_REQUEST);
        if (db.queryForList("""
                SELECT command_no FROM receipt_outbox WHERE command_no=? AND outcome='SUCCESS' FOR UPDATE
                """,commandNo.toString()).isEmpty()) throw new ResponseStatusException(CONFLICT);
        db.update("""
            INSERT INTO return_response(return_no,command_no,decision) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE return_no=return_no
            """,returnNo.toString(),commandNo.toString(),decision);
        if (db.queryForList("""
                SELECT return_no FROM return_response WHERE return_no=? AND command_no=? AND decision=?
                """,returnNo.toString(),commandNo.toString(),decision).isEmpty())
            throw new ResponseStatusException(CONFLICT);
        log.info("traceId={} returnNo={} decision={}",trace,returnNo,decision);
        return Map.of("returnNo",returnNo.toString(),"commandNo",commandNo.toString(),"decision",decision);
    }

    @GetMapping("/mock/v1/transfers/{commandNo}")
    public Map<String,String> lookup(@PathVariable UUID commandNo,
            @RequestHeader(value="X-Demo-Token",defaultValue="") String supplied,
            @RequestHeader("X-Trace-Id") UUID trace) {
        if (token.isBlank() || !token.equals(supplied)) throw new ResponseStatusException(FORBIDDEN);
        var rows = db.query("""
            SELECT a.acceptance_no,a.ticket_no,a.amount_fen,r.receipt_no,r.outcome
            FROM exchange_acceptance a LEFT JOIN receipt_outbox r ON r.command_no=a.command_no
            WHERE a.command_no=?
            """,(rs,i) -> Map.of("requestId",commandNo.toString(),"acceptanceNo",rs.getString(1),
                "billNo",rs.getString(2),"amountFen",rs.getBigDecimal(3).toPlainString(),
                "receiptNo",rs.getString(4)==null ? "" : rs.getString(4),
                "status",rs.getString(5)==null ? "ACCEPTED" : rs.getString(5)),commandNo.toString());
        log.info("traceId={} commandNo={} lookup found={}",trace,commandNo,!rows.isEmpty());
        return rows.isEmpty() ? Map.of("requestId",commandNo.toString(),"status","NOT_FOUND") : rows.get(0);
    }

    @PostMapping("/mock/v1/transfers/{commandNo}/receipts/{outcome}")
    @ResponseStatus(ACCEPTED)
    @Transactional
    public Map<String,String> enqueue(@PathVariable UUID commandNo, @PathVariable String outcome,
            @RequestHeader(value="X-Demo-Token",defaultValue="") String supplied) {
        if (token.isBlank() || !token.equals(supplied)) throw new ResponseStatusException(FORBIDDEN);
        if (!Set.of("SUCCESS","FAILED").contains(outcome)) throw new ResponseStatusException(BAD_REQUEST);
        String id=commandNo.toString();
        if (db.queryForList("SELECT command_no FROM exchange_acceptance WHERE command_no=? FOR UPDATE",id).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
        db.update("""
            INSERT INTO receipt_outbox(command_no,receipt_no,outcome) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE command_no=command_no
            """,id,UUID.randomUUID().toString(),outcome);
        var receipts=db.queryForList("SELECT receipt_no FROM receipt_outbox WHERE command_no=? AND outcome=?",
                String.class,id,outcome);
        if (receipts.isEmpty()) throw new ResponseStatusException(CONFLICT);
        return Map.of("receiptNo",receipts.get(0),"outcome",outcome);
    }

    record Receipt(String requestId,String acceptanceNo,String receiptNo,String billNo,String amountFen,String outcome) {}

    @Scheduled(fixedDelay=2000,initialDelay=2000)
    public void deliver() {
        var pending=db.query("""
            SELECT a.command_no,a.acceptance_no,r.receipt_no,a.ticket_no,a.amount_fen,r.outcome
            FROM receipt_outbox r JOIN exchange_acceptance a ON a.command_no=r.command_no
            WHERE r.delivered_at IS NULL AND r.attempts<6 AND r.next_attempt<=NOW(3) ORDER BY r.next_attempt LIMIT 10
            """,(rs,n)->new Receipt(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                    rs.getBigDecimal(5).toPlainString(),rs.getString(6)));
        for (var r:pending) {
            if (db.update("""
                UPDATE receipt_outbox SET next_attempt=TIMESTAMPADD(SECOND,10 << attempts,NOW(3)),attempts=attempts+1
                WHERE command_no=? AND delivered_at IS NULL AND attempts<6 AND next_attempt<=NOW(3)
                """,r.requestId())!=1) continue;
            String trace=UUID.randomUUID().toString();
            try {
                var request=HttpRequest.newBuilder(callback).timeout(Duration.ofSeconds(5))
                        .header("X-Trace-Id",trace).header("X-Demo-Token",token).header("Content-Type","application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(r))).build();
                var response=client.send(request,HttpResponse.BodyHandlers.ofString());
                if (response.statusCode()!=200) throw new IllegalStateException("HTTP "+response.statusCode());
                var ack=json.readTree(response.body());
                if (!r.receiptNo().equals(ack.path("receiptNo").asText())
                        || !Set.of("RECORDED","DUPLICATE").contains(ack.path("result").asText()))
                    throw new IllegalStateException("Invalid receipt acknowledgement");
                db.update("UPDATE receipt_outbox SET delivered_at=NOW(3) WHERE receipt_no=?",r.receiptNo());
                log.info("traceId={} commandNo={} receiptNo={} delivered",trace,r.requestId(),r.receiptNo());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("traceId={} commandNo={} receiptNo={} retry reason={}",
                        trace,r.requestId(),r.receiptNo(),e.getClass().getSimpleName());
            }
        }
    }
}

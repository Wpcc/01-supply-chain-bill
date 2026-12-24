package demo.command;

import demo.api.ExchangeReceipts;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@DubboService
public class ReceiptService implements ExchangeReceipts {
    private static final Logger log = LoggerFactory.getLogger(ReceiptService.class);
    private final JdbcTemplate db;
    public ReceiptService(JdbcTemplate db) { this.db = db; }

    @Override
    @Transactional
    public String record(String commandNo, String acceptanceNo, String receiptNo, String ticket,
                         String amount, String outcome, String traceId) {
        for (String id : List.of(commandNo,acceptanceNo,receiptNo,traceId))
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Invalid identifier");
        if (!Set.of("SUCCESS","FAILED").contains(outcome)) return "CONFLICT";
        var rows = db.queryForList("""
            SELECT status,acceptance_no,ticket_no,amount,apply_no FROM command_record
            WHERE command_no=? FOR UPDATE
            """,commandNo);
        if (rows.isEmpty()) return "NOT_FOUND";
        var row = rows.get(0);
        if (!ticket.equals(row.get("ticket_no")) || !amount.equals(row.get("amount").toString()))
            return "CONFLICT";
        if (Set.of("READY","UNKNOWN").contains(row.get("status"))) return "RETRY";
        if (!acceptanceNo.equals(row.get("acceptance_no"))) return "CONFLICT";
        if (!"ACCEPTED".equals(row.get("status"))) {
            var existing = db.queryForList("""
                SELECT receipt_no FROM command_result WHERE command_no=? AND result_code=?
                """,String.class,commandNo,outcome);
            return outcome.equals(row.get("status")) && existing.contains(receiptNo) ? "DUPLICATE" : "CONFLICT";
        }
        try {
            db.update("INSERT INTO command_result(command_no,receipt_no,result_code) VALUES(?,?,?)",
                    commandNo,receiptNo,outcome);
        } catch (DuplicateKeyException e) {
            return "CONFLICT";
        }
        if (db.update("UPDATE command_record SET status=? WHERE command_no=? AND status='ACCEPTED'",
                outcome,commandNo)!=1) throw new IllegalStateException("Command state changed");
        log.info("traceId={} applyNo={} commandNo={} receiptNo={} outcome={}",
                traceId,row.get("apply_no"),commandNo,receiptNo,outcome);
        return "RECORDED";
    }
}

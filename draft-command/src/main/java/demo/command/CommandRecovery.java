package demo.command;

import demo.api.Exchange;
import demo.api.ExchangeReceipts;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CommandRecovery {
    private static final Logger log = LoggerFactory.getLogger(CommandRecovery.class);
    private final JdbcTemplate db;
    private final ExchangeReceipts receipts;
    @DubboReference(check=false,retries=0,timeout=3500)
    private Exchange exchange;

    public CommandRecovery(JdbcTemplate db, ExchangeReceipts receipts) {
        this.db=db;
        this.receipts=receipts;
    }

    record Due(String id, String ticket, String amount, String status, String acceptance, int attempts) {}

    @Scheduled(fixedDelay=5000,initialDelay=5000)
    public void scan() {
        var due=db.query("""
            SELECT command_no,ticket_no,amount,status,acceptance_no,check_attempts
            FROM command_record WHERE status IN ('UNKNOWN','ACCEPTED') AND check_attempts<6
            AND next_check<=NOW(3) ORDER BY next_check LIMIT 10
            """,(rs,i)->new Due(rs.getString(1),rs.getString(2),rs.getBigDecimal(3).toPlainString(),
                    rs.getString(4),rs.getString(5),rs.getInt(6)));
        for (var item:due) {
            String trace=UUID.randomUUID().toString();
            try {
                // Claim one attempt atomically. A crashed worker cannot strand a permanent lease.
                if (db.update("""
                    UPDATE command_record SET check_attempts=check_attempts+1,
                      next_check=TIMESTAMPADD(SECOND,?,NOW(3))
                    WHERE command_no=? AND status=? AND check_attempts=? AND next_check<=NOW(3)
                    """,10 << item.attempts(),item.id(),item.status(),item.attempts())!=1) continue;
                String action=verify(item,trace);
                log.info("traceId={} commandNo={} attempt={} recovery={}",trace,item.id(),item.attempts()+1,action);
            } catch (RuntimeException e) {
                log.warn("traceId={} commandNo={} attempt={} lookup unresolved",trace,item.id(),item.attempts()+1,e);
            }
        }
    }

    private String verify(Due item,String trace) {
        var reply=exchange.lookup(item.id(),trace);
        String status=reply.get("status");
        boolean unknown="UNKNOWN".equals(item.status());
        if ("NOT_FOUND".equals(status)) {
            if (!unknown) return conflict(item);
            if (db.queryForObject("SELECT COUNT(*) FROM command_record WHERE command_no=? AND status='UNKNOWN'",
                    Integer.class,item.id())==0) return "STALE";
            String ack=exchange.submit(item.id(),item.ticket(),item.amount(),trace);
            accept(item,ack);
            return "RESENT";
        }
        String ack=reply.get("acceptanceNo");
        if (!item.ticket().equals(reply.get("ticket")) || !item.amount().equals(reply.get("amount"))
                || (!unknown && !Objects.equals(item.acceptance(),ack))) return conflict(item);
        if (unknown) accept(item,ack);
        if ("ACCEPTED".equals(status)) return "AWAITING_RESULT";
        String result=receipts.record(item.id(),ack,reply.get("receiptNo"),item.ticket(),item.amount(),status,trace);
        return "CONFLICT".equals(result) ? conflict(item) : result;
    }

    private void accept(Due item,String ack) {
        if (!UUID.fromString(ack).toString().equals(ack)) throw new IllegalStateException("Invalid acceptance");
        db.update("""
            UPDATE command_record SET status='ACCEPTED',acceptance_no=?,check_attempts=0,
                next_check=TIMESTAMPADD(SECOND,30,NOW(3)) WHERE command_no=? AND status='UNKNOWN'
            """,ack,item.id());
    }

    private String conflict(Due item) {
        db.update("UPDATE command_record SET check_attempts=6 WHERE command_no=? AND status IN ('UNKNOWN','ACCEPTED')",item.id());
        log.error("commandNo={} exchange mismatch, manual review required",item.id());
        return "MANUAL";
    }
}

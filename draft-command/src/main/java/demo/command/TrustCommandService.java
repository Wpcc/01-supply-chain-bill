package demo.command;

import demo.api.TrustCommands;
import demo.api.Exchange;
import org.apache.dubbo.config.annotation.DubboReference;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.transaction.annotation.Transactional;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;

@DubboService
public class TrustCommandService implements TrustCommands {
    private static final Logger log = LoggerFactory.getLogger(TrustCommandService.class);
    private final JdbcTemplate db;

    @DubboReference(check=false,retries=0,timeout=3500)
    private Exchange exchange;

    public TrustCommandService(JdbcTemplate db) { this.db = db; }

    private void validate(long tenant, long enterprise, String applyNo, String traceId) {
        if (tenant <= 0 || enterprise <= 0 || !UUID.fromString(applyNo).toString().equals(applyNo)
                || !UUID.fromString(traceId).toString().equals(traceId))
            throw new IllegalArgumentException("Invalid command query");
    }

    @Override
    @Transactional
    public List<Map<String,String>> prepare(long tenant, long enterprise, String applyNo,
                                          Map<String,String> amounts, String traceId) {
        validate(tenant,enterprise,applyNo,traceId);
        if (amounts == null || amounts.isEmpty() || amounts.size()>20)
            throw new IllegalArgumentException("Invalid command batch");
        var tickets = new TreeMap<String,BigDecimal>();
        amounts.forEach((ticket,value) -> {
            if (ticket == null || !ticket.matches("DEMO[0-9]{3}") || value == null
                    || !value.matches("[0-9]{1,18}[.][0-9]{2}") || new BigDecimal(value).signum()<=0)
                throw new IllegalArgumentException("Invalid command item");
            tickets.put(ticket,new BigDecimal(value));
        });

        // One application UUID owns one immutable set of tickets, even on concurrent retries.
        db.update("""
                INSERT INTO command_batch(apply_no,tenant_id,enterprise_id) VALUES(?,?,?)
                ON DUPLICATE KEY UPDATE apply_no=apply_no
                """,applyNo,tenant,enterprise);
        var batch = db.queryForList("""
                SELECT apply_no FROM command_batch WHERE apply_no=? AND tenant_id=? AND enterprise_id=? FOR UPDATE
                """,String.class,applyNo,tenant,enterprise);
        if (batch.isEmpty()) throw new IllegalStateException("Command owner mismatch");
        var existing = list(tenant,enterprise,applyNo,traceId);
        if (!existing.isEmpty()) {
            if (existing.size()!=tickets.size() || existing.stream().anyMatch(row ->
                    !new BigDecimal(row.get("amount")).equals(tickets.get(row.get("ticket")))))
                throw new IllegalStateException("Command batch mismatch");
            return existing;
        }
        db.batchUpdate("""
                INSERT INTO command_record(command_no,tenant_id,enterprise_id,apply_no,ticket_no,amount,status)
                VALUES(?,?,?,?,?,?,'READY')
                """,tickets.entrySet().stream().map(e -> new Object[]{UUID.randomUUID().toString(),tenant,
                        enterprise,applyNo,e.getKey(),e.getValue()}).toList());
        return list(tenant,enterprise,applyNo,traceId);
    }

    @Override
    public String respond(long tenant, long enterprise, String applyNo, String commandNo, String returnNo,
                          String decision, String traceId) {
        validate(tenant,enterprise,applyNo,traceId);
        var original=find(tenant,enterprise,applyNo,commandNo,traceId);
        if (!"SUCCESS".equals(original.get("status")) || original.get("receiptNo")==null
                || !Set.of("SIGN","REJECT").contains(decision))
            throw new IllegalStateException("Transfer not eligible for return");
        String result=exchange.respond(commandNo,returnNo,decision,traceId);
        log.info("traceId={} returnNo={} commandNo={} decision={}",traceId,returnNo,commandNo,result);
        return result;
    }

    @Override
    public Map<String,String> dispatch(long tenant, long enterprise, String applyNo, String commandNo, String traceId) {
        validate(tenant,enterprise,applyNo,traceId);
        var row = find(tenant,enterprise,applyNo,commandNo,traceId);
        if (row.isEmpty() || !"READY".equals(row.get("status"))) return row;
        // Persist intent before I/O. Only the recovery worker can resend an uncertain command.
        if (db.update("""
                UPDATE command_record SET status='UNKNOWN',next_check=TIMESTAMPADD(SECOND,10,NOW(3))
                WHERE command_no=? AND status='READY'
                """,commandNo)!=1) return find(tenant,enterprise,applyNo,commandNo,traceId);
        // No DB transaction across HTTP. Concurrent attempts use the same channel idempotency key.
        String acceptance;
        try {
            acceptance = exchange.submit(commandNo,row.get("ticket"),row.get("amount"),traceId);
            if (!UUID.fromString(acceptance).toString().equals(acceptance))
                throw new IllegalStateException("Invalid acknowledgement");
        } catch (RuntimeException e) {
            log.warn("traceId={} applyNo={} commandNo={} exchange outcome unknown",traceId,applyNo,commandNo,e);
            return find(tenant,enterprise,applyNo,commandNo,traceId);
        }
        db.update("""
                UPDATE command_record SET status='ACCEPTED',acceptance_no=?,next_check=TIMESTAMPADD(SECOND,30,NOW(3))
                WHERE command_no=? AND status IN ('READY','UNKNOWN')
                """,acceptance,commandNo);
        log.info("traceId={} applyNo={} commandNo={} acceptanceNo={}",traceId,applyNo,commandNo,acceptance);
        return find(tenant,enterprise,applyNo,commandNo,traceId);
    }

    private Map<String,String> find(long tenant, long enterprise, String applyNo, String commandNo, String traceId) {
        return list(tenant,enterprise,applyNo,traceId).stream()
                .filter(r -> r.get("commandNo").equals(commandNo)).findFirst().orElseGet(HashMap::new);
    }

    @Override
    public List<Map<String,String>> list(long tenant, long enterprise, String applyNo, String traceId) {
        validate(tenant,enterprise,applyNo,traceId);
        List<Map<String,String>> rows = db.query("""
                SELECT c.command_no, ticket_no, status, amount, acceptance_no, r.receipt_no, c.check_attempts
                FROM command_record c LEFT JOIN command_result r ON r.command_no=c.command_no
                WHERE tenant_id=? AND enterprise_id=? AND apply_no=? ORDER BY ticket_no
                """, (rs,i) -> {
                    Map<String,String> row = new HashMap<>();
                    row.put("commandNo",rs.getString(1));
                    row.put("ticket",rs.getString(2));
                    row.put("status",rs.getString(3));
                    row.put("amount",rs.getBigDecimal(4).toPlainString());
                    if (rs.getString(5)!=null) row.put("acceptanceNo",rs.getString(5));
                    if (rs.getString(6)!=null) row.put("receiptNo",rs.getString(6));
                    if (Set.of("ACCEPTED","UNKNOWN").contains(row.get("status"))) {
                        row.put("checks",rs.getString(7));
                        row.put("recovery",rs.getInt(7)>=6 ? "MANUAL" : "SCHEDULED");
                    }
                    return row;
                },tenant,enterprise,applyNo);
        log.info("traceId={} applyNo={} commands={}",traceId,applyNo,rows.size());
        return rows;
    }
}

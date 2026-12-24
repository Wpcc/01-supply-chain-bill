package demo.store;

import demo.api.TrustInventory;
import demo.store.ReservationMapper.Command;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DubboService
public class TrustInventoryService implements TrustInventory {
    private static final Logger log = LoggerFactory.getLogger(TrustInventoryService.class);
    private final JdbcTemplate jdbc;
    private final ReservationMapper reservations;
    private final TransactionTemplate tx;

    public TrustInventoryService(JdbcTemplate jdbc, ReservationMapper reservations, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.reservations = reservations;
        this.tx = tx;
    }

    private record Bill(String state, int version, BigDecimal face, LocalDate due, boolean pledged) {}

    private static String rejection(Bill bill, String ticket, LocalDate date) {
        if (bill == null) return "NOT_FOUND:" + ticket;
        if (!"AVAILABLE".equals(bill.state())) return "OCCUPIED:" + ticket;
        if (bill.due()==null || bill.face().signum()<=0) return "INCOMPLETE:" + ticket;
        if (!date.isBefore(bill.due())) return "MATURED:" + ticket;
        if (bill.pledged()) return "PLEDGED:" + ticket;
        return null;
    }

    @Override
    public String preCheck(long tenant, long enterprise, String date, List<String> tickets, String traceId) {
        if (tenant <= 0 || enterprise <= 0 || tickets == null || tickets.isEmpty() || tickets.size()>20
                || tickets.stream().anyMatch(t -> t == null || !t.matches("DEMO[0-9]{3}"))
                || new HashSet<>(tickets).size()!=tickets.size()) {
            throw new IllegalArgumentException("Invalid trust batch");
        }
        LocalDate day = LocalDate.parse(date);
        if (day.isBefore(LocalDate.now(ZoneId.of("Asia/Shanghai")))) return "INVALID_DATE";
        var args = new ArrayList<Object>();
        args.add(tenant);
        args.add(enterprise);
        args.addAll(tickets);
        String markers = String.join(",", Collections.nCopies(tickets.size(), "?"));
        Map<String,Bill> bills = new HashMap<>();
        jdbc.query("""
            SELECT b.ticket_no,b.status,b.version,b.face_amount,t.maturity,t.pledged
            FROM bill_inventory b LEFT JOIN inventory_terms t ON t.inventory_id=b.id
            WHERE b.tenant_id=? AND b.enterprise_id=? AND b.ticket_no IN (%s)
            """.formatted(markers), rs -> {
                bills.put(rs.getString("ticket_no"), new Bill(rs.getString("status"),rs.getInt("version"),
                        rs.getBigDecimal("face_amount"),rs.getObject("maturity",LocalDate.class),rs.getBoolean("pledged")));
            }, args.toArray());
        log.info("traceId={} trust precheck count={}",traceId,tickets.size());
        for (String ticket : tickets) {
            String reason = rejection(bills.get(ticket), ticket, day);
            if (reason != null) return reason;
        }
        return "OK";
    }

    @Override
    public Map<String,String> process(long tenant, long enterprise, String applyNo, String date,
                                      List<String> tickets, boolean release, String traceId) {
        if (tenant <= 0 || enterprise <= 0 || !UUID.fromString(applyNo).toString().equals(applyNo)
                || tickets.isEmpty() || tickets.size() > 20
                || tickets.stream().anyMatch(t -> !t.matches("DEMO[0-9]{3}"))
                || !tickets.equals(tickets.stream().distinct().sorted().toList())) {
            throw new IllegalArgumentException("Invalid trust batch");
        }
        LocalDate businessDate = LocalDate.parse(date);
        var answer = tx.execute(s -> {
            String list = String.join(",", tickets);
            // Serialize retries on the same durable batch, including a timeout after commit.
            jdbc.update("""
                INSERT INTO trust_batch(apply_no,tenant_id,enterprise_id,tickets,business_date,result)
                VALUES(?,?,?,?,?,'NEW') ON DUPLICATE KEY UPDATE apply_no=apply_no
                """, applyNo, tenant, enterprise, list, businessDate);
            var existing = jdbc.queryForMap("""
                SELECT result,amounts FROM trust_batch WHERE apply_no=? AND tenant_id=?
                AND enterprise_id=? AND tickets=? AND business_date=? FOR UPDATE
                """, applyNo, tenant, enterprise, list, businessDate);
            String result = (String)existing.get("result");
            String amounts = (String)existing.get("amounts");
            if ("NEW".equals(result) || (release && "LOCKED".equals(result))) {
                List<Bill> bills = new ArrayList<>();
                result = change(tenant, enterprise, applyNo, tickets, businessDate, release, traceId, bills);
                if ("LOCKED".equals(result)) {
                    amounts = String.join(",", bills.stream().map(b -> b.face().toPlainString()).toList());
                }
                jdbc.update("UPDATE trust_batch SET result=?,amounts=? WHERE apply_no=?", result, amounts, applyNo);
            }
            Map<String,String> reply = new HashMap<>();
            reply.put("result", result);
            if (amounts != null) {
                String[] values = amounts.split(",");
                for (int i=0; i<tickets.size(); i++) reply.put(tickets.get(i), values[i]);
            }
            return reply;
        });
        log.info("traceId={} applyNo={} release={} result={}", traceId, applyNo, release, answer.get("result"));
        return answer;
    }

    @Override
    public String receive(long tenant,long enterprise,String applyNo,String ticket,String commandNo,
                          String returnNo,String traceId) {
        for (String id : List.of(applyNo,commandNo,returnNo,traceId))
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Invalid identifier");
        if (!ticket.matches("DEMO[0-9]{3}") || tenant<=0 || enterprise<=0)
            throw new IllegalArgumentException("Invalid owner or ticket");
        String result=tx.execute(s -> {
            // Only the exact transfer that produced the current inventory version can be reversed.
            int version=jdbc.queryForObject("""
                SELECT f.inventory_version FROM trust_posting p
                JOIN trust_batch b ON b.apply_no=p.apply_no
                JOIN inventory_flow f ON f.tenant_id=b.tenant_id AND f.enterprise_id=b.enterprise_id
                WHERE p.apply_no=? AND p.ticket_no=? AND p.command_no=? AND p.outcome='SUCCESS'
                AND b.tenant_id=? AND b.enterprise_id=? AND f.ticket_no=? AND f.request_id=?
                AND f.event_type='TRANSFERRED' FOR UPDATE
                """,Integer.class,applyNo,ticket,commandNo,tenant,enterprise,ticket,"XT:"+applyNo+":"+ticket);
            var prior=jdbc.queryForList("SELECT return_no FROM trust_return_posting WHERE command_no=? FOR UPDATE",
                    String.class,commandNo);
            if (!prior.isEmpty()) {
                if (!prior.contains(returnNo)) throw new IllegalStateException("Already returned");
                return "RECEIVED";
            }
            var cmd=new Command(tenant,enterprise,ticket,"RT:"+returnNo,"TRUST",false,traceId);
            if (reservations.change(cmd,version,"TRANSFERRED","AVAILABLE")!=1)
                throw new IllegalStateException("Transfer version mismatch");
            reservations.append(cmd,"RECEIVED",version+1);
            jdbc.update("INSERT INTO trust_return_posting(command_no,return_no,inventory_version) VALUES(?,?,?)",
                    commandNo,returnNo,version+1);
            return "RECEIVED";
        });
        log.info("traceId={} returnNo={} ticket={} posting={}",traceId,returnNo,ticket,result);
        return result;
    }

    @Override
    public String settle(long tenant, long enterprise, String applyNo, String ticket, String amount,
                         String commandNo, String receiptNo, String outcome, String traceId) {
        for (String id : List.of(applyNo,commandNo,receiptNo,traceId))
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Invalid identifier");
        if (tenant<=0 || enterprise<=0 || !ticket.matches("DEMO[0-9]{3}")
                || !Set.of("SUCCESS","FAILED").contains(outcome))
            throw new IllegalArgumentException("Invalid posting");
        boolean success = "SUCCESS".equals(outcome);
        String event = success ? "TRANSFERRED" : "RELEASED";
        var cmd = new Command(tenant,enterprise,ticket,"XT:"+applyNo+":"+ticket,"TRUST",!success,traceId);
        String result = tx.execute(s -> {
            var batch = jdbc.queryForMap("""
                SELECT tickets,amounts,result FROM trust_batch
                WHERE apply_no=? AND tenant_id=? AND enterprise_id=? FOR UPDATE
                """,applyNo,tenant,enterprise);
            var tickets = Arrays.asList(batch.get("tickets").toString().split(","));
            int index = tickets.indexOf(ticket);
            if (index<0 || !Set.of("LOCKED","SETTLING","SETTLED").contains(batch.get("result"))
                    || !amount.equals(batch.get("amounts").toString().split(",")[index]))
                throw new IllegalStateException("Batch mismatch");

            // A failed ticket may already belong to a newer order. Check the original posting first.
            var prior = jdbc.queryForList("""
                SELECT command_no,receipt_no,outcome FROM trust_posting WHERE apply_no=? AND ticket_no=?
                """,applyNo,ticket);
            if (!prior.isEmpty()) {
                var row = prior.get(0);
                if (!commandNo.equals(row.get("command_no")) || !receiptNo.equals(row.get("receipt_no"))
                        || !outcome.equals(row.get("outcome")))
                    throw new IllegalStateException("Conflicting posting");
                return event;
            }
            int version = jdbc.queryForObject("""
                SELECT version FROM bill_inventory WHERE tenant_id=? AND enterprise_id=?
                  AND ticket_no=? AND face_amount=? AND status='LOCKED' FOR UPDATE
                """,Integer.class,tenant,enterprise,ticket,new BigDecimal(amount));
            if (reservations.change(cmd,version,"LOCKED",success ? "TRANSFERRED" : "AVAILABLE")!=1)
                throw new IllegalStateException("Inventory changed");
            if (jdbc.update("""
                UPDATE inventory_lock SET state=?,released_at=NOW(3)
                WHERE tenant_id=? AND enterprise_id=? AND request_id=? AND ticket_no=?
                  AND purpose='TRUST' AND state='LOCKED'
                """,success ? "CONSUMED" : "RELEASED",tenant,enterprise,cmd.ref(),ticket)!=1)
                throw new IllegalStateException("Not lock owner");
            reservations.append(cmd,event,version+1);
            jdbc.update("""
                INSERT INTO trust_posting(apply_no,ticket_no,command_no,receipt_no,outcome) VALUES(?,?,?,?,?)
                """,applyNo,ticket,commandNo,receiptNo,outcome);
            int count = jdbc.queryForObject("SELECT COUNT(*) FROM trust_posting WHERE apply_no=?",Integer.class,applyNo);
            jdbc.update("UPDATE trust_batch SET result=? WHERE apply_no=?",
                    count==tickets.size() ? "SETTLED" : "SETTLING",applyNo);
            return event;
        });
        log.info("traceId={} applyNo={} ticket={} receiptNo={} posting={}",traceId,applyNo,ticket,receiptNo,result);
        return result;
    }

    private String change(long tenant, long enterprise, String no, List<String> tickets, LocalDate date,
                          boolean release, String trace, List<Bill> bills) {
        if (!release && date.isBefore(LocalDate.now(ZoneId.of("Asia/Shanghai")))) return "INVALID_DATE";
        // Always take row locks in ticket order. Validate the entire set before writing.
        for (String ticket : tickets) {
            List<Bill> rows = jdbc.query("""
                SELECT b.status,b.version,b.face_amount,t.maturity,t.pledged
                FROM bill_inventory b LEFT JOIN inventory_terms t ON t.inventory_id=b.id
                WHERE b.tenant_id=? AND b.enterprise_id=? AND b.ticket_no=? FOR UPDATE
                """, (rs,i) -> new Bill(rs.getString(1),rs.getInt(2),rs.getBigDecimal(3),
                    rs.getObject(4,LocalDate.class),rs.getBoolean(5)), tenant, enterprise, ticket);
            if (rows.isEmpty()) return "NOT_FOUND:" + ticket;
            Bill bill = rows.get(0);
            if (!release) {
                String reason = rejection(bill, ticket, date);
                if (reason != null) return reason;
            }
            bills.add(bill);
        }
        for (int i=0; i<tickets.size(); i++) {
            String ticket = tickets.get(i);
            // A colon cannot occur in public single-ticket request IDs.
            Command cmd = new Command(tenant, enterprise, ticket, "XT:"+no+":"+ticket, "TRUST", release, trace);
            int version = bills.get(i).version();
            if (reservations.change(cmd, version, release ? "LOCKED" : "AVAILABLE",
                    release ? "AVAILABLE" : "LOCKED") != 1) throw new IllegalStateException("Inventory changed");
            if (!release) reservations.reserve(cmd);
            else if (reservations.release(cmd) != 1) throw new IllegalStateException("Not lock owner");
            reservations.append(cmd, release ? "RELEASED" : "LOCKED", version + 1);
        }
        return release ? "RELEASED" : "LOCKED";
    }
}

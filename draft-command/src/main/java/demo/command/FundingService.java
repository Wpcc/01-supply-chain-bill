package demo.command;

import demo.api.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import org.apache.dubbo.config.annotation.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

@DubboService
public class FundingService implements FundingReceipts {
    private static final Logger log=LoggerFactory.getLogger(FundingService.class);
    private final JdbcTemplate db;
    @DubboReference(check=false,retries=0,timeout=4000)
    private BankPayouts payouts;
    @DubboReference(check=false,retries=0,timeout=5000)
    private CreditLimits limits;
    private String cursor="";

    public FundingService(JdbcTemplate db) { this.db=db; }

    private record Entry(long tenant,long enterprise,String id,String bank,String instruction,
                         String fingerprint,String acceptance) {}

    private Entry row(ResultSet r,int n) throws SQLException {
        return new Entry(r.getLong("tenant"),r.getLong("enterprise"),r.getString("application"),
                r.getString("bank"),r.getString("instruction"),r.getString("fingerprint"),r.getString("acceptance"));
    }

    public Map<String,String> status(long t,long e,String id) {
        return db.query("""
            SELECT i.state,i.acceptance,i.bank,f.* FROM discount_instruction i
            LEFT JOIN discount_funding f ON f.instruction=i.instruction
            WHERE i.tenant=? AND i.enterprise=? AND i.application=?
            """,(r,n)->{
                Map<String,String> m=new HashMap<>();
                m.put("applyNo",id);
                m.put("bank",r.getString("bank"));
                if(!"ACCEPTED".equals(r.getString("state"))) {
                    m.put("status","NOT_ACCEPTED");
                    return m;
                }
                m.put("acceptance",r.getString("acceptance"));
                if(r.getString("receipt")==null) {
                    m.put("status","WAITING");
                    return m;
                }
                m.put("status",r.getString("outcome"));
                m.put("paid",r.getBigDecimal("paid").toPlainString());
                m.put("receipt",r.getString("receipt"));
                m.put("creditState",r.getString("credit_state"));
                m.put("source",r.getString("source"));
                m.put("receivedAt",r.getString("received_at"));
                return m;
            },t,e,id).stream().findFirst().orElse(Map.of("applyNo",id,"status","NOT_ACCEPTED"));
    }

    // A notification is only a hint. Verify the bank record using the local acceptance.
    public boolean notifyResult(String acceptance,String receipt) {
        if(acceptance==null || receipt==null) return false;
        var a=db.query("SELECT * FROM discount_instruction WHERE acceptance=? AND state='ACCEPTED'",
            this::row,acceptance).stream().findFirst().orElse(null);
        return a!=null && acceptance.equals(a.acceptance) && receive(a,receipt);
    }

    private boolean receive(Entry a,String hint) {
        var existing=db.query("SELECT receipt FROM discount_funding WHERE instruction=?",
            (r,n)->r.getString(1),a.instruction);
        if(!existing.isEmpty()) return existing.get(0).equals(hint);
        var result=payouts.lookup(a.tenant,a.enterprise,a.id,a.acceptance);
        if(result==null || result.isEmpty()) return false;
        var form=new HashMap<>(result);
        String receipt=form.remove("receipt");
        String outcome=form.remove("outcome");
        String paid=form.remove("paid");
        if(!a.instruction.equals(form.remove("instruction")) || !a.acceptance.equals(form.remove("acceptance"))
            || !a.bank.equals(form.get("bank")) || !a.fingerprint.equals(DiscountBank.fingerprint(form))
            || receipt==null || !receipt.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
            || (hint!=null && !hint.equals(receipt)) || paid==null ||
            !paid.matches("[0-9]{1,16}[.][0-9]{2}") ||
            !("FUNDED".equals(outcome) && paid.equals(form.get("proceeds"))
            || "FAILED".equals(outcome) && paid.equals("0.00"))) {
            log.error("applyNo={} acceptance={} funding mismatch",a.id,a.acceptance);
            return false;
        }
        String source=hint==null?"QUERY":"CALLBACK";
        db.update("""
            INSERT INTO discount_funding(instruction,acceptance,receipt,outcome,paid,source,next_attempt)
            VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE instruction=instruction
            """,a.instruction,a.acceptance,receipt,outcome,new BigDecimal(paid),source,LocalDateTime.now());
        boolean saved=db.queryForObject("""
            SELECT COUNT(*) FROM discount_funding WHERE instruction=? AND receipt=? AND outcome=? AND paid=?
            """,Integer.class,a.instruction,receipt,outcome,new BigDecimal(paid))==1;
        log.info("applyNo={} receipt={} outcome={} source={} saved={}",a.id,receipt,outcome,source,saved);
        return saved;
    }

    @Scheduled(initialDelay=15000,fixedDelay=15000)
    void recover() {
        var batch=db.query("""
            SELECT i.* FROM discount_instruction i LEFT JOIN discount_funding f ON i.instruction=f.instruction
            WHERE i.state='ACCEPTED' AND i.acceptance>? AND f.instruction IS NULL
            ORDER BY i.acceptance LIMIT 20
            """,this::row,cursor);
        for(var a:batch) {
            cursor=a.acceptance;
            try { receive(a,null); }
            catch(RuntimeException ex) { log.warn("applyNo={} funding lookup pending",a.id,ex); }
        }
        if(batch.size()<20) cursor="";
    }

    private record Pending(Entry entry,String receipt,boolean funded) {}

    @Scheduled(initialDelay=3000,fixedDelay=3000)
    void settle() {
        var batch=db.query("""
            SELECT i.*,f.receipt,f.outcome FROM discount_funding f JOIN discount_instruction i
            ON i.instruction=f.instruction AND i.acceptance=f.acceptance
            WHERE f.credit_state='PENDING' AND f.next_attempt<=? AND i.state='ACCEPTED'
            ORDER BY f.next_attempt LIMIT 20
            """,(r,n)->new Pending(row(r,n),r.getString("receipt"),"FUNDED".equals(r.getString("outcome"))),
            LocalDateTime.now());
        for(var item:batch) {
            var a=item.entry;
            if(db.update("""
                UPDATE discount_funding SET attempts=attempts+1,next_attempt=?
                WHERE instruction=? AND credit_state='PENDING' AND next_attempt<=?
                """,LocalDateTime.now().plusSeconds(15),a.instruction,LocalDateTime.now())==0) continue;
            try {
                String state=limits.settle(a.tenant,a.enterprise,a.bank,a.id,item.receipt,item.funded);
                if(!(item.funded?"USED":"RELEASED").equals(state)) {
                    if(!"CONFLICT".equals(state)) throw new IllegalStateException("Unexpected credit result "+state);
                    log.error("applyNo={} credit receipt conflict",a.id);
                }
                db.update("""
                    UPDATE discount_funding SET credit_state=?,settled_at=?
                    WHERE instruction=? AND credit_state='PENDING'
                    """,state,"CONFLICT".equals(state)?null:LocalDateTime.now(),a.instruction);
                log.info("applyNo={} receipt={} credit={}",a.id,item.receipt,state);
            } catch(RuntimeException ex) { log.warn("applyNo={} credit settlement pending",a.id,ex); }
        }
    }
}
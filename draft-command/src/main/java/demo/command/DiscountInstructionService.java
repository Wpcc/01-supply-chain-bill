package demo.command;

import demo.api.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import org.apache.dubbo.config.annotation.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

@DubboService
public class DiscountInstructionService implements DiscountSubmission {
    private static final Logger log=LoggerFactory.getLogger(DiscountInstructionService.class);
    private final JdbcTemplate db;
    @DubboReference(check=false,retries=0,timeout=5000)
    private DiscountBank bank;

    public DiscountInstructionService(JdbcTemplate db) { this.db=db; }

    private record Entry(long tenant,long enterprise,String id,String bank,String instruction,
                         String hash,String state,String acceptance,int attempts,int checks) {
        Map<String,String> view() {
            Map<String,String> out=new HashMap<>();
            out.put("applyNo",id);
            out.put("bank",bank);
            out.put("instruction",instruction);
            out.put("status",state);
            out.put("attempts",String.valueOf(attempts));
            out.put("checks",String.valueOf(checks));
            if(acceptance!=null) out.put("acceptance",acceptance);
            return out;
        }
    }

    private Entry row(ResultSet r,int n) throws SQLException {
        return new Entry(r.getLong("tenant"),r.getLong("enterprise"),r.getString("application"),
            r.getString("bank"),r.getString("instruction"),r.getString("fingerprint"),r.getString("state"),
            r.getString("acceptance"),r.getInt("attempts"),r.getInt("checks"));
    }

    private Entry find(long t,long e,String id) {
        return db.query("SELECT * FROM discount_instruction WHERE tenant=? AND enterprise=? AND application=?",
            this::row,t,e,id).stream().findFirst().orElse(null);
    }

    public Map<String,String> status(long t,long e,String id) {
        var entry=find(t,e,id);
        return entry==null?Map.of("applyNo",id,"status","NOT_SUBMITTED"):entry.view();
    }

    public Map<String,String> submit(long t,long e,String id,Map<String,String> form) {
        String hash=DiscountBank.fingerprint(form);
        db.update("""
            INSERT INTO discount_instruction(tenant,enterprise,application,bank,instruction,fingerprint,state)
            VALUES(?,?,?,?,?,?,'READY') ON DUPLICATE KEY UPDATE application=application
            """,t,e,id,form.get("bank"),UUID.randomUUID().toString(),hash);
        var a=find(t,e,id);
        if(!a.hash.equals(hash)) return Map.of("status","CONFLICT","applyNo",id);
        if(a.state.equals("UNKNOWN") && a.checks>=6) check(a);
        // Persist uncertainty before the remote call. A crash here is recovered by lookup.
        if(db.update("""
            UPDATE discount_instruction SET state='UNKNOWN',attempts=attempts+1,checks=0,next_check=?
            WHERE instruction=? AND state='READY'
            """,LocalDateTime.now().plusSeconds(15),a.instruction)==1) {
            try {
                var response=bank.accept(t,e,id,a.instruction,form);
                if(response!=null && !response.isEmpty()) record(a,response);
                else log.warn("applyNo={} instruction={} missing response",id,a.instruction);
            } catch(RuntimeException ex) {
                log.warn("applyNo={} instruction={} pending verification",id,a.instruction,ex);
            }
        }
        return status(t,e,id);
    }

    private void record(Entry a,Map<String,String> response) {
        String number=response.get("acceptance");
        boolean match=a.instruction.equals(response.get("instruction")) && a.hash.equals(response.get("fingerprint"))
            && a.bank.equals(response.get("bank")) && number!=null &&
            number.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        String state=match?"ACCEPTED":"CONFLICT";
        db.update("""
            UPDATE discount_instruction SET state=?,acceptance=?,next_check=NULL
            WHERE instruction=? AND state IN ('UNKNOWN','READY')
            """,state,match?number:null,a.instruction);
        log.info("applyNo={} instruction={} result={}",a.id,a.instruction,state);
    }

    private void check(Entry a) {
        if(db.update("""
            UPDATE discount_instruction SET checks=checks+1,next_check=?
            WHERE instruction=? AND state='UNKNOWN' AND attempts=? AND checks=? AND next_check<=?
            """,LocalDateTime.now().plusSeconds(15),a.instruction,a.attempts,a.checks,LocalDateTime.now())!=1) return;
        try {
            var response=bank.lookup(a.tenant,a.enterprise,a.id);
            if(response==null) return;
            if(!response.isEmpty()) record(a,response);
            else db.update("""
                UPDATE discount_instruction SET state='READY',next_check=NULL
                WHERE instruction=? AND state='UNKNOWN' AND attempts=? AND checks=?
                """,a.instruction,a.attempts,a.checks+1);
        } catch(RuntimeException ex) {
            log.warn("applyNo={} instruction={} lookup unavailable",a.id,a.instruction,ex);
        }
    }

    @Scheduled(initialDelay=5000,fixedDelay=5000)
    void reconcile() {
        db.query("""
            SELECT * FROM discount_instruction WHERE state='UNKNOWN' AND checks<6 AND next_check<=?
            ORDER BY next_check LIMIT 20
            """,this::row,LocalDateTime.now()).forEach(this::check);
    }
}
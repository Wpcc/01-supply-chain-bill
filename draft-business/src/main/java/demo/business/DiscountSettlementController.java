package demo.business;

import demo.api.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.slf4j.*;
import org.springframework.jdbc.core.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/discount/applications/{id}/settlement")
public class DiscountSettlementController {
    private static final Logger log=LoggerFactory.getLogger(DiscountSettlementController.class);
    private static final String SELECT="""
        SELECT a.tenant_id,a.enterprise_id,a.apply_no,a.bank_code,a.ticket_no,a.face_amount,a.interest,
               s.receipt,s.outcome,s.state,s.attempts,s.last_error,s.posted_at
        FROM discount_apply a LEFT JOIN discount_settlement s ON a.apply_no=s.apply_no
        WHERE a.status='APPROVED'
        """;
    private final JdbcTemplate db;
    private String cursor="";
    @DubboReference(check=false,retries=0,timeout=5000)
    private FundingReceipts funding;
    @DubboReference(check=false,retries=0,timeout=5000)
    private CreditLimits limits;
    @DubboReference(url="${inventory.url}",check=false,retries=0,timeout=5000)
    private DiscountPosting store;

    DiscountSettlementController(JdbcTemplate db) { this.db=db; }

    record Result(String applyNo,String receipt,String outcome,String state,int attempts,String lastError,
                  LocalDateTime postedAt) {}
    private record Work(long tenant,long enterprise,String bank,String ticket,BigDecimal amount,
                        BigDecimal interest,Result result) {}
    private static final RowMapper<Work> ROW=(r,n)->new Work(r.getLong("tenant_id"),r.getLong("enterprise_id"),
        r.getString("bank_code"),r.getString("ticket_no"),r.getBigDecimal("face_amount"),r.getBigDecimal("interest"),
        new Result(r.getString("apply_no"),r.getString("receipt"),r.getString("outcome"),
            Objects.requireNonNullElse(r.getString("state"),"WAITING"),r.getInt("attempts"),
            r.getString("last_error"),r.getObject("posted_at",LocalDateTime.class)));

    private Work work(String user,UUID id) {
        var o=Owner.of(user);
        if(o==null) throw new ResponseStatusException(FORBIDDEN);
        return db.query(SELECT+" AND a.tenant_id=? AND a.enterprise_id=? AND a.apply_no=?",ROW,
            o.tenant(),o.enterprise(),id.toString()).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }

    @GetMapping
    Result status(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        return work(user,id).result;
    }

    @PostMapping("/retry")
    Result retry(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        run(work(user,id));
        return status(user,id);
    }

    @Scheduled(initialDelay=5000,fixedDelay=5000)
    void recover() {
        var batch=db.query(SELECT+"""
             AND a.apply_no>? AND (s.apply_no IS NULL OR
                (s.state='PENDING' AND s.attempts<6 AND s.next_attempt<=?))
             ORDER BY a.apply_no LIMIT 20
            """,ROW,cursor,LocalDateTime.now());
        for(var w:batch) {
            cursor=w.result.applyNo;
            run(w);
        }
        if(batch.size()<20) cursor="";
    }

    private void run(Work w) {
        var r=w.result;
        if(!Set.of("WAITING","PENDING").contains(r.state)) return;
        String id=r.applyNo;
        boolean claimed=false;
        try {
            var f=funding.status(w.tenant,w.enterprise,id);
            String outcome=f.get("status");
            boolean funded="FUNDED".equals(outcome);
            if(!funded && !"FAILED".equals(outcome)) return;
            String receipt=f.get("receipt");
            if(receipt==null || !id.equals(f.get("applyNo")) || !w.bank.equals(f.get("bank"))
                || (r.receipt!=null && (!r.receipt.equals(receipt) || !outcome.equals(r.outcome)))) {
                log.error("applyNo={} inconsistent funding reference",id);
                return;
            }
            if("PENDING".equals(f.get("creditState"))) return;
            if(r.receipt==null) db.update("""
                INSERT INTO discount_settlement(apply_no,receipt,outcome,next_attempt) VALUES(?,?,?,?)
                ON DUPLICATE KEY UPDATE apply_no=apply_no
                """,id,receipt,outcome,LocalDateTime.now());
            claimed=db.update("""
                UPDATE discount_settlement SET attempts=attempts+1,next_attempt=?,last_error='IN_PROGRESS'
                WHERE apply_no=? AND receipt=? AND outcome=? AND state='PENDING' AND attempts=? AND next_attempt<=?
                """,LocalDateTime.now().plusSeconds(15),id,receipt,outcome,r.attempts,LocalDateTime.now())==1;
            if(!claimed) return;
            String credit=funded?"USED":"RELEASED";
            String expected=funded?"DISCOUNTED":"RELEASED";
            String amount=w.amount.toPlainString();
            boolean valid=credit.equals(f.get("creditState"))
                && (funded?w.amount.subtract(w.interest):BigDecimal.ZERO).compareTo(new BigDecimal(f.get("paid")))==0
                && limits.settled(w.tenant,w.enterprise,w.bank,id,receipt,amount,credit);
            String result=valid?store.post(w.tenant,w.enterprise,id,w.ticket,amount,receipt,outcome):"CONFLICT";
            if(!expected.equals(result) && !"CONFLICT".equals(result)) throw new IllegalStateException("Unexpected posting");
            boolean ok=expected.equals(result);
            db.update("""
                UPDATE discount_settlement SET state=?,posted_at=?,last_error=?
                WHERE apply_no=? AND receipt=? AND state='PENDING' AND attempts=?
                """,result,ok?LocalDateTime.now():null,ok?null:(valid?"INVENTORY_MISMATCH":"FUNDING_MISMATCH"),
                id,receipt,r.attempts+1);
            log.info("applyNo={} receipt={} posting={} attempt={}",id,receipt,result,r.attempts+1);
        } catch(RuntimeException ex) {
            log.warn("applyNo={} settlement pending",id,ex);
            if(claimed) db.update("""
                UPDATE discount_settlement SET last_error='RETRY_REQUIRED'
                WHERE apply_no=? AND state='PENDING' AND attempts=?
                """,id,r.attempts+1);
        }
    }
}
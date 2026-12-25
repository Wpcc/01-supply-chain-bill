package demo.thirdparty;

import demo.api.*;
import java.util.*;
import org.apache.dubbo.config.annotation.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

@DubboService
public class PayoutService implements BankPayouts {
    private static final Logger log=LoggerFactory.getLogger(PayoutService.class);
    private final JdbcTemplate db;
    @DubboReference(check=false,retries=0,timeout=8000)
    private FundingReceipts commands;

    public PayoutService(JdbcTemplate db) { this.db=db; }

    public Map<String,String> lookup(long t,long e,String id,String acceptance) {
        return db.query("""
            SELECT b.*,p.receipt,p.outcome,p.paid FROM discount_intake b JOIN bank_payout p USING(acceptance)
            WHERE b.tenant=? AND b.enterprise=? AND b.application=? AND b.acceptance=?
            """,(r,n)->{
                Map<String,String> result=new HashMap<>();
                for(String k:List.of("bank","ticket","agreement","instruction","acceptance","receipt","outcome"))
                    result.put(k,r.getString(k));
                result.put("amount",r.getBigDecimal("face_amount").toPlainString());
                for(String k:List.of("interest","proceeds","paid"))
                    result.put(k,r.getBigDecimal(k).toPlainString());
                result.put("annualBps",r.getString("annual_bps"));
                result.put("valueDate",r.getString("value_date"));
                result.put("maturity",r.getString("maturity"));
                result.put("contract",r.getString("contract_ref"));
                result.put("invoice",r.getString("invoice_ref"));
                return result;
            },t,e,id,acceptance).stream().findFirst().orElse(Map.of());
    }

    private record Notice(String acceptance,String receipt) {}

    @Scheduled(initialDelay=3000,fixedDelay=3000)
    void deliver() {
        var batch=db.query("""
            SELECT acceptance,receipt FROM bank_payout WHERE delivery='PENDING'
            AND next_attempt<=NOW(3) AND attempts<6 ORDER BY next_attempt LIMIT 10
            """,(r,n)->new Notice(r.getString(1),r.getString(2)));
        for(var n:batch) {
            if(db.update("""
                UPDATE bank_payout SET attempts=attempts+1,next_attempt=DATE_ADD(NOW(3),INTERVAL 15 SECOND)
                WHERE acceptance=? AND delivery='PENDING' AND next_attempt<=NOW(3) AND attempts<6
                """,n.acceptance)==0) continue;
            try {
                if(commands.notifyResult(n.acceptance,n.receipt)) {
                    db.update("UPDATE bank_payout SET delivery='DELIVERED' WHERE acceptance=?",n.acceptance);
                    log.info("acceptance={} receipt={} delivered",n.acceptance,n.receipt);
                }
            } catch(RuntimeException ex) {
                log.warn("acceptance={} notification pending",n.acceptance,ex);
            }
        }
    }
}
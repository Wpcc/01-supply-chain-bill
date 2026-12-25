package demo.thirdparty;

import demo.api.DiscountBank;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

@DubboService
public class DiscountIntake implements DiscountBank {
    private final JdbcTemplate db;
    private final String lostReply;

    public DiscountIntake(JdbcTemplate db,@Value("${demo.bank.lost-reply:}") String lostReply) {
        this.db=db;
        this.lostReply=lostReply;
    }

    public Map<String,String> lookup(long t,long e,String id) {
        return db.query("""
            SELECT bank,instruction,fingerprint,acceptance FROM discount_intake
            WHERE tenant=? AND enterprise=? AND application=?
            """,(r,n)->Map.of("bank",r.getString(1),"instruction",r.getString(2),
                "fingerprint",r.getString(3),"acceptance",r.getString(4)),t,e,id)
            .stream().findFirst().orElse(Map.of());
    }

    public Map<String,String> accept(long t,long e,String id,String instruction,Map<String,String> f) {
        var prior=lookup(t,e,id);
        if(!prior.isEmpty()) return prior;
        String bank=f.get("bank");
        var face=new BigDecimal(f.get("amount"));
        var interest=new BigDecimal(f.get("interest"));
        var proceeds=new BigDecimal(f.get("proceeds"));
        var start=LocalDate.parse(f.get("valueDate"));
        var end=LocalDate.parse(f.get("maturity"));
        int rate=Integer.parseInt(f.get("annualBps"));
        long days=ChronoUnit.DAYS.between(start,end);
        var calculated=face.multiply(BigDecimal.valueOf(rate)).multiply(BigDecimal.valueOf(days))
            .divide(BigDecimal.valueOf(3600000),2,RoundingMode.HALF_UP);
        if(days<=0 || rate<=0 || !end.isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))
            || interest.compareTo(calculated)!=0 || face.compareTo(interest.add(proceeds))!=0)
            throw new IllegalArgumentException("Invalid quote");
        // Verify both bank receipts belong to this application and this agreement.
        String acceptance=UUID.randomUUID().toString();
        db.update("""
            INSERT INTO discount_intake(tenant,enterprise,application,bank,instruction,fingerprint,acceptance,
                ticket,face_amount,interest,proceeds,annual_bps,value_date,maturity,agreement,contract_ref,invoice_ref)
            SELECT a.tenant,a.enterprise,?,a.bank,?,?,?,?,?,?,?,?,?,?,a.agreement,c.receipt,i.receipt
            FROM bank_agreement a JOIN bank_upload c USING(tenant,enterprise,bank)
            JOIN bank_upload i USING(tenant,enterprise,bank)
            WHERE a.tenant=? AND a.enterprise=? AND a.bank=? AND a.agreement=?
              AND c.application=? AND c.kind='CONTRACT' AND c.receipt=?
              AND i.application=? AND i.kind='INVOICE' AND i.receipt=?
            ON DUPLICATE KEY UPDATE acceptance=discount_intake.acceptance
            """,id,instruction,DiscountBank.fingerprint(f),acceptance,f.get("ticket"),face,interest,proceeds,rate,
                start,end,t,e,bank,f.get("agreement"),id,f.get("contract"),id,f.get("invoice"));
        var result=lookup(t,e,id);
        if(result.isEmpty()) throw new IllegalStateException("Missing bank evidence");
        if(id.equals(lostReply) && acceptance.equals(result.get("acceptance"))) return Map.of();
        return result;
    }
}
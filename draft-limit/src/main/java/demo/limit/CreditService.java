package demo.limit;

import demo.api.CreditLimits;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DubboService
public class CreditService implements CreditLimits {
    private static final Logger log=LoggerFactory.getLogger(CreditService.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    public CreditService(JdbcTemplate db,TransactionTemplate tx) {
        this.db=db;
        this.tx=tx;
    }

    private record Key(long tenant,long enterprise,String bank) {}
    private record Hold(String bank,BigDecimal amount,String state,String receipt) {}
    private record Account(BigDecimal total,BigDecimal frozen,BigDecimal used,LocalDate expires,long revision) {
        BigDecimal remaining() { return total.subtract(frozen).subtract(used); }
        boolean expired() { return expires.isBefore(LocalDate.now(ZoneId.of("Asia/Shanghai"))); }
        Map<String,String> view() {
            return Map.of("total",total.toPlainString(),"frozen",frozen.toPlainString(),"used",used.toPlainString(),
                "available",remaining().toPlainString(),"expires",expires.toString(),"revision",Long.toString(revision),
                "status",expired()?"EXPIRED":"ACTIVE");
        }
    }

    private Account row(ResultSet rs) throws SQLException {
        return new Account(rs.getBigDecimal("total"),rs.getBigDecimal("frozen"),rs.getBigDecimal("utilized"),
            rs.getDate("expires").toLocalDate(),rs.getLong("revision"));
    }

    private Account account(Key k,boolean lock) {
        return db.query("SELECT * FROM credit_account WHERE tenant=? AND enterprise=? AND bank=?"+(lock?" FOR UPDATE":""),
            (rs,n)->row(rs),k.tenant,k.enterprise,k.bank).stream().findFirst().orElse(null);
    }

    private Hold hold(Key k,String id) {
        return db.query("SELECT * FROM credit_hold WHERE tenant=? AND enterprise=? AND application=?",
            (r,n)->new Hold(r.getString("bank"),r.getBigDecimal("amount"),r.getString("state"),r.getString("bank_ref")),
            k.tenant,k.enterprise,id).stream().findFirst().orElse(null);
    }

    public Map<String,String> balance(long t,long e,String bank) {
        var a=account(new Key(t,e,bank),false);
        return a==null?Map.of():a.view();
    }

    public List<Map<String,String>> history(long t,long e,String bank,int page) {
        if(page<1 || page>1000000) throw new IllegalArgumentException("page");
        return db.query("""
            SELECT * FROM credit_flow WHERE tenant=? AND enterprise=? AND bank=? ORDER BY revision DESC LIMIT 20 OFFSET ?
            """,(r,n)->{
                Map<String,String> data=new HashMap<>(row(r).view());
                data.remove("status");
                data.put("event",r.getString("event_type"));
                data.put("reference",r.getString("reference_no"));
                data.put("amount",r.getBigDecimal("amount").toPlainString());
                data.put("createdAt",r.getString("created_at"));
                return data;
            },t,e,bank,(page-1)*20);
    }

    public boolean held(long t,long e,String bank,String id,String amount) {
        return db.queryForObject("""
            SELECT COUNT(*) FROM credit_hold h JOIN credit_account a USING(tenant,enterprise,bank)
            WHERE tenant=? AND enterprise=? AND bank=? AND application=? AND state='FROZEN'
              AND amount=? AND expires>=?
            """,Integer.class,t,e,bank,id,money(amount),LocalDate.now(ZoneId.of("Asia/Shanghai")))==1;
    }

    public boolean settled(long t,long e,String bank,String id,String receipt,String amount,String state) {
        if(!Set.of("USED","RELEASED").contains(state)) return false;
        return db.queryForObject("""
            SELECT COUNT(*) FROM credit_hold h JOIN credit_flow f USING(tenant,enterprise,bank)
            WHERE h.tenant=? AND h.enterprise=? AND h.bank=? AND h.application=? AND h.bank_ref=?
            AND h.amount=? AND h.state=? AND f.reference_no=h.application AND f.event_type=h.state AND f.amount=h.amount
            """,Integer.class,t,e,bank,id,receipt,money(amount),state)==1;
    }

    public String status(long t,long e,String bank,String id) {
        var h=hold(new Key(t,e,bank),id);
        return h==null || !bank.equals(h.bank)?"NONE":h.state;
    }

    private BigDecimal money(String value) {
        if(value==null || !value.matches("[0-9]{1,16}([.][0-9]{1,2})?")) throw new IllegalArgumentException("amount");
        return new BigDecimal(value).setScale(2);
    }

    // Account row is always locked first. Hold, balance and journal commit together.
    private String save(Key k,Account next,String event,String ref,BigDecimal amount) {
        if(next.remaining().signum()<0 || next.frozen.signum()<0) throw new IllegalStateException("Invalid balance");
        if(db.update("""
            UPDATE credit_account SET total=?,frozen=?,utilized=?,expires=?,revision=revision+1
            WHERE tenant=? AND enterprise=? AND bank=? AND revision=?
            """,next.total,next.frozen,next.used,next.expires,k.tenant,k.enterprise,k.bank,next.revision)!=1)
            throw new IllegalStateException("Stale balance");
        db.update("""
            INSERT INTO credit_flow(tenant,enterprise,bank,revision,event_type,reference_no,amount,total,frozen,utilized,expires)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """,k.tenant,k.enterprise,k.bank,next.revision+1,event,ref,amount,next.total,next.frozen,next.used,next.expires);
        return event;
    }

    public String configure(long t,long e,String bank,String request,long revision,String value,String expires) {
        var k=new Key(t,e,bank);
        var total=money(value);
        var end=LocalDate.parse(expires);
        return tx.execute(txStatus->{
            var a=account(k,true);
            if(a==null) return "NOT_FOUND";
            var old=db.query("""
                SELECT * FROM credit_flow WHERE tenant=? AND enterprise=? AND bank=? AND event_type='CONFIGURED' AND reference_no=?
                """,(r,n)->row(r),t,e,bank,request).stream().findFirst().orElse(null);
            if(old!=null) return old.revision==revision+1 && total.equals(old.total) && end.equals(old.expires)
                ?"CONFIGURED":"CONFLICT";
            if(a.revision!=revision) return "CONFLICT";
            if(total.compareTo(a.frozen.add(a.used))<0) return "BELOW_COMMITTED";
            return save(k,new Account(total,a.frozen,a.used,end,a.revision),"CONFIGURED",request,total);
        });
    }

    public String freeze(long t,long e,String bank,String id,String value) {
        var k=new Key(t,e,bank);
        var amount=money(value);
        if(amount.signum()<=0) throw new IllegalArgumentException("amount");
        String result=tx.execute(txStatus->{
            var a=account(k,true);
            if(a==null) return "NOT_FOUND";
            var h=hold(k,id);
            if(h!=null) return bank.equals(h.bank) && amount.equals(h.amount)?h.state:"CONFLICT";
            if(a.expired()) return "EXPIRED";
            if(amount.compareTo(a.remaining())>0) return "INSUFFICIENT";
            db.update("""
                INSERT INTO credit_hold(tenant,enterprise,bank,application,amount,state) VALUES(?,?,?,?,?,'FROZEN')
                """,t,e,bank,id,amount);
            return save(k,new Account(a.total,a.frozen.add(amount),a.used,a.expires,a.revision),"FROZEN",id,amount);
        });
        log.info("applyNo={} bank={} freeze={}",id,bank,result);
        return result;
    }

    public String settle(long t,long e,String bank,String id,String receipt,boolean funded) {
        if(receipt==null || !receipt.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("receipt");
        var k=new Key(t,e,bank);
        String target=funded?"USED":"RELEASED";
        String result=tx.execute(txStatus->{
            var a=account(k,true);
            if(a==null) return "NOT_FOUND";
            var h=hold(k,id);
            if(h==null || !bank.equals(h.bank)) return "NOT_FOUND";
            if(!"FROZEN".equals(h.state))
                return target.equals(h.state) && receipt.equals(h.receipt)?target:"CONFLICT";
            if(db.queryForObject("""
                SELECT COUNT(*) FROM credit_hold WHERE tenant=? AND enterprise=? AND bank=? AND bank_ref=?
                """,Integer.class,t,e,bank,receipt)>0) return "CONFLICT";
            if(db.update("""
                UPDATE credit_hold SET state=?,bank_ref=? WHERE tenant=? AND enterprise=? AND application=? AND state='FROZEN'
                """,target,receipt,t,e,id)!=1) throw new IllegalStateException("Stale reservation");
            return save(k,new Account(a.total,a.frozen.subtract(h.amount),funded?a.used.add(h.amount):a.used,
                a.expires,a.revision),target,id,h.amount);
        });
        log.info("applyNo={} bank={} settlement={}",id,bank,result);
        return result;
    }
}
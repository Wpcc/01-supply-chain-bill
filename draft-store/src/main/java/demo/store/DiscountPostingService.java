package demo.store;

import demo.api.DiscountPosting;
import java.math.BigDecimal;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DubboService
public class DiscountPostingService implements DiscountPosting {
    private static final Logger log=LoggerFactory.getLogger(DiscountPostingService.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    public DiscountPostingService(JdbcTemplate db,TransactionTemplate tx) {
        this.db=db;
        this.tx=tx;
    }

    public String post(long t,long e,String id,String ticket,String value,String receipt,String outcome) {
        if(!UUID.fromString(id).toString().equals(id) || !UUID.fromString(receipt).toString().equals(receipt)
            || !Set.of("FUNDED","FAILED").contains(outcome)) throw new IllegalArgumentException("Invalid posting");
        boolean funded=outcome.equals("FUNDED");
        String event=funded?"DISCOUNTED":"RELEASED";
        String ref="DT:"+id;
        var amount=new BigDecimal(value);
        String result=tx.execute(status->{
            // Serialize with other owners of the same inventory. Replay is checked before inspecting today's lock.
            var versions=db.query("""
                SELECT version FROM bill_inventory WHERE tenant_id=? AND enterprise_id=? AND ticket_no=? FOR UPDATE
                """,(r,n)->r.getInt(1),t,e,ticket);
            if(versions.isEmpty()) return "CONFLICT";
            var prior=db.query("""
                SELECT * FROM discount_posting WHERE tenant=? AND enterprise=? AND application=? FOR UPDATE
                """,(r,n)->ticket.equals(r.getString("ticket")) && amount.compareTo(r.getBigDecimal("amount"))==0
                    && receipt.equals(r.getString("receipt")) && event.equals(r.getString("event_type")),
                t,e,id);
            if(!prior.isEmpty()) return prior.get(0)?event:"CONFLICT";
            int version=versions.get(0);
            if(db.queryForObject("""
                SELECT COUNT(*) FROM inventory_flow WHERE tenant_id=? AND enterprise_id=? AND ticket_no=?
                AND request_id=? AND event_type='LOCKED' AND inventory_version=?
                """,Integer.class,t,e,ticket,ref,version)!=1) return "CONFLICT";
            if(db.update("""
                UPDATE bill_inventory SET status=?,version=version+1
                WHERE tenant_id=? AND enterprise_id=? AND ticket_no=? AND face_amount=? AND status='LOCKED' AND version=?
                """,funded?"DISCOUNTED":"AVAILABLE",t,e,ticket,amount,version)!=1) return "CONFLICT";
            if(db.update("""
                UPDATE inventory_lock SET state=?,released_at=NOW(3)
                WHERE tenant_id=? AND enterprise_id=? AND ticket_no=? AND request_id=? AND purpose='DISCOUNT' AND state='LOCKED'
                """,funded?"CONSUMED":"RELEASED",t,e,ticket,ref)!=1) {
                status.setRollbackOnly();
                return "CONFLICT";
            }
            db.update("""
                INSERT INTO inventory_flow(tenant_id,enterprise_id,ticket_no,request_id,event_type,inventory_version,trace_id)
                VALUES(?,?,?,?,?,?,?)
                """,t,e,ticket,ref,event,version+1,receipt);
            db.update("""
                INSERT INTO discount_posting(tenant,enterprise,application,ticket,amount,receipt,event_type,inventory_version)
                VALUES(?,?,?,?,?,?,?,?)
                """,t,e,id,ticket,amount,receipt,event,version+1);
            return event;
        });
        log.info("applyNo={} receipt={} posting={}",id,receipt,result);
        return result;
    }
}
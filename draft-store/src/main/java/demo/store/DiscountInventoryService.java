package demo.store;

import demo.api.DiscountInventory;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.jdbc.core.JdbcTemplate;

@DubboService
public class DiscountInventoryService implements DiscountInventory {
    private final JdbcTemplate db;
    private final Reservations locks;

    public DiscountInventoryService(JdbcTemplate db,Reservations locks) {
        this.db=db;
        this.locks=locks;
    }

    public boolean held(long t,long e,String application,String ticket,String amount,String maturity) {
        return db.queryForObject("""
            SELECT COUNT(*) FROM bill_inventory i JOIN inventory_terms m ON m.inventory_id=i.id
            JOIN inventory_lock l USING(tenant_id,enterprise_id,ticket_no)
            WHERE i.tenant_id=? AND i.enterprise_id=? AND i.ticket_no=? AND i.status='LOCKED'
              AND i.face_amount=? AND m.maturity=? AND m.pledged=0
              AND l.request_id=? AND l.purpose='DISCOUNT' AND l.state='LOCKED'
            """,Integer.class,t,e,ticket,new BigDecimal(amount),LocalDate.parse(maturity),"DT:"+application)==1;
    }

    public Map<String,String> inspect(long tenant,long enterprise,String ticket) {
        return snapshot(tenant,enterprise,ticket,false);
    }

    private Map<String,String> snapshot(long tenant,long enterprise,String ticket,boolean lock) {
        String sql="""
            SELECT face_amount,maturity,pledged,status FROM bill_inventory i
            JOIN inventory_terms t ON t.inventory_id=i.id
            WHERE tenant_id=? AND enterprise_id=? AND ticket_no=?
            """;
        return db.query(sql+(lock?" FOR UPDATE":""),(r,n)->Map.of(
            "amount",r.getBigDecimal(1).toPlainString(),"maturity",r.getString(2),
            "status",r.getBoolean(3)?"PLEDGED":r.getString(4)),tenant,enterprise,ticket)
            .stream().findFirst().orElse(Map.of());
    }

    public String reserve(long tenant,long enterprise,String ticket,String applyNo,String amount,
                          String maturity,String valueDate,boolean release) {
        var cmd=new ReservationMapper.Command(tenant,enterprise,ticket,"DT:"+UUID.fromString(applyNo),
            "DISCOUNT",release,applyNo);
        return locks.discount(cmd,()->{
            var current=snapshot(tenant,enterprise,ticket,true);
            var today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
            return today.toString().equals(valueDate) && LocalDate.parse(maturity).isAfter(today)
                && "AVAILABLE".equals(current.get("status")) && maturity.equals(current.get("maturity"))
                && new BigDecimal(amount).compareTo(new BigDecimal(current.get("amount")))==0;
        });
    }
}
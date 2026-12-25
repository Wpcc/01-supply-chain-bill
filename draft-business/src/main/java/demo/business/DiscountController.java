package demo.business;

import demo.api.DiscountInventory;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/discount")
public class DiscountController {
    private static final Logger log=LoggerFactory.getLogger(DiscountController.class);
    private final JdbcTemplate db;
    @DubboReference(url="${inventory.url}",check=false,retries=0,timeout=5000)
    private DiscountInventory inventory;

    DiscountController(JdbcTemplate db) { this.db=db; }

    record Bank(String code,String name,int annualBps,int maxDays,BigDecimal ceiling) {}
    record Quote(String bank,String ticket,BigDecimal amount,int annualBps,LocalDate valueDate,
                 LocalDate maturity,long days,BigDecimal interest,BigDecimal proceeds) {}
    record Submit(String requestId,Quote quote) {}
    record Order(String applyNo,String requestId,Quote quote,String status) {}

    private Owner owner(String user) {
        var o=Owner.of(user);
        if(o==null) throw new ResponseStatusException(FORBIDDEN);
        return o;
    }

    @GetMapping("/banks")
    List<Bank> banks(@RequestHeader("X-Demo-User") String user) {
        var o=owner(user);
        return db.query("""
            SELECT bank_code,bank_name,annual_bps,max_days,ceiling FROM discount_offer
            WHERE tenant_id=? AND enterprise_id=? AND enabled=1 ORDER BY bank_code
            """,(r,n)->new Bank(r.getString(1),r.getString(2),r.getInt(3),r.getInt(4),r.getBigDecimal(5)),
            o.tenant(),o.enterprise());
    }

    static Quote price(Bank bank,String ticket,BigDecimal amount,LocalDate date,LocalDate maturity) {
        long days=ChronoUnit.DAYS.between(date,maturity);
        if(days<=0 || days>bank.maxDays() || amount.signum()<=0 || amount.compareTo(bank.ceiling())>0)
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY,"Outside offer limits");
        var interest=amount.multiply(BigDecimal.valueOf(bank.annualBps())).multiply(BigDecimal.valueOf(days))
            .divide(BigDecimal.valueOf(3600000),2,RoundingMode.HALF_UP);
        if(interest.compareTo(amount)>=0) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        return new Quote(bank.code(),ticket,amount,bank.annualBps(),date,maturity,days,interest,amount.subtract(interest));
    }

    @GetMapping("/quote")
    Quote quote(@RequestHeader("X-Demo-User") String user,@RequestParam String bank,@RequestParam String ticket) {
        var o=owner(user);
        if(!ticket.matches("DEMO[0-9]{3}")) throw new ResponseStatusException(BAD_REQUEST);
        var offer=banks(user).stream().filter(b->b.code().equals(bank)).findFirst()
            .orElseThrow(()->new ResponseStatusException(FORBIDDEN));
        Map<String,String> bill;
        try {
            bill=inventory.inspect(o.tenant(),o.enterprise(),ticket);
        } catch(RpcException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Inventory unavailable",e);
        }
        if(bill.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        if(!"AVAILABLE".equals(bill.get("status"))) throw new ResponseStatusException(CONFLICT);
        return price(offer,ticket,new BigDecimal(bill.get("amount")),LocalDate.now(ZoneId.of("Asia/Shanghai")),
            LocalDate.parse(bill.get("maturity")));
    }

    private Optional<Order> find(Owner o,String key,boolean byRequest) {
        return db.query("SELECT * FROM discount_apply WHERE tenant_id=? AND enterprise_id=? AND "+
            (byRequest?"request_id=?":"apply_no=?"),(r,n)->{
                var date=r.getDate("value_date").toLocalDate();
                var maturity=r.getDate("maturity").toLocalDate();
                var amount=r.getBigDecimal("face_amount");
                var interest=r.getBigDecimal("interest");
                var q=new Quote(r.getString("bank_code"),r.getString("ticket_no"),amount,r.getInt("annual_bps"),
                    date,maturity,ChronoUnit.DAYS.between(date,maturity),interest,amount.subtract(interest));
                return new Order(r.getString("apply_no"),r.getString("request_id"),q,r.getString("status"));
            },o.tenant(),o.enterprise(),key).stream().findFirst();
    }

    @GetMapping("/applications/{id}")
    Order detail(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        return find(owner(user),id.toString(),false).orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }

    static void confirm(Quote q,Quote input) {
        if(!q.ticket().equals(input.ticket()) || !q.bank().equals(input.bank()) ||
            !q.valueDate().equals(input.valueDate()) || !q.maturity().equals(input.maturity()) ||
            q.days()!=input.days() || q.annualBps()!=input.annualBps() ||
            input.amount()==null || input.interest()==null || input.proceeds()==null ||
            q.amount().compareTo(input.amount())!=0 || q.interest().compareTo(input.interest())!=0 ||
            q.proceeds().compareTo(input.proceeds())!=0) throw new ResponseStatusException(CONFLICT,"Quote changed");
    }

    @PostMapping("/applications")
    Order submit(@RequestHeader("X-Demo-User") String user,@RequestBody Submit body) {
        var o=owner(user);
        var input=body.quote();
        if(body.requestId()==null || !body.requestId().matches("[A-Z0-9_-]{1,48}") ||
            input==null || input.ticket()==null || input.bank()==null) throw new ResponseStatusException(BAD_REQUEST);
        var prior=find(o,body.requestId(),true);
        if(prior.isEmpty()) {
            try {
                var q=quote(user,input.bank(),input.ticket());
                confirm(q,input);
                db.update("""
                    INSERT INTO discount_apply(apply_no,tenant_id,enterprise_id,request_id,bank_code,ticket_no,
                    face_amount,annual_bps,value_date,maturity,interest,status)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,'LOCKING') ON DUPLICATE KEY UPDATE apply_no=discount_apply.apply_no
                    """,UUID.randomUUID().toString(),o.tenant(),o.enterprise(),body.requestId(),q.bank(),q.ticket(),
                    q.amount(),q.annualBps(),q.valueDate(),q.maturity(),q.interest());
            } catch(ResponseStatusException e) {
                if(find(o,body.requestId(),true).isEmpty()) throw e;
            }
        }
        var order=find(o,body.requestId(),true).orElseThrow();
        confirm(order.quote(),input);
        return advance(o,order);
    }

    @PostMapping("/applications/{id}/cancel")
    Order cancel(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        var o=owner(user);
        db.update("""
            UPDATE discount_apply SET status='RELEASING'
            WHERE tenant_id=? AND enterprise_id=? AND apply_no=? AND status='PENDING_REVIEW'
            """,o.tenant(),o.enterprise(),id.toString());
        var order=detail(user,id);
        if(!Set.of("RELEASING","CANCELLED").contains(order.status())) throw new ResponseStatusException(CONFLICT);
        return advance(o,order);
    }

    private Order advance(Owner o,Order order) {
        boolean release=order.status().equals("RELEASING");
        if(!release && !order.status().equals("LOCKING")) return order;
        var q=order.quote();
        String result;
        try {
            result=inventory.reserve(o.tenant(),o.enterprise(),q.ticket(),order.applyNo(),q.amount().toPlainString(),
                q.maturity().toString(),q.valueDate().toString(),release);
        } catch(RpcException ex) {
            log.warn("discount applyNo={} pending {}",order.applyNo(),order.status(),ex);
            return order;
        }
        log.info("discount applyNo={} phase={} inventory={}",order.applyNo(),order.status(),result);
        String next=switch(result) {
            case "LOCKED" -> release?null:"PENDING_REVIEW";
            case "RELEASED" -> release?"CANCELLED":null;
            case "INELIGIBLE","OCCUPIED","NOT_FOUND" -> release?null:"FAILED";
            default -> null;
        };
        if(next!=null) db.update("UPDATE discount_apply SET status=? WHERE apply_no=? AND status=?",
            next,order.applyNo(),order.status());
        return find(o,order.applyNo(),false).orElseThrow();
    }

    @Scheduled(fixedDelay=15000,initialDelay=15000)
    void recover() {
        db.query("""
            SELECT tenant_id,enterprise_id,apply_no FROM discount_apply
            WHERE status IN ('LOCKING','RELEASING') AND updated_at<NOW(3)-INTERVAL 15 SECOND
            ORDER BY updated_at LIMIT 20
            """,(r,n)->Map.entry(new Owner(r.getLong(1),r.getLong(2)),r.getString(3)))
            .forEach(row->{
                var o=row.getKey();
                if(db.update("""
                    UPDATE discount_apply SET updated_at=NOW(3) WHERE apply_no=?
                    AND status IN ('LOCKING','RELEASING') AND updated_at<NOW(3)-INTERVAL 15 SECOND
                    """,row.getValue())==1) advance(o,find(o,row.getValue(),false).orElseThrow());
            });
    }
}
package demo.business;

import demo.api.DiscountInventory;
import demo.api.DiscountReview;
import org.springframework.jdbc.core.RowMapper;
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

    @DubboReference(check=false,retries=0,timeout=5000)
    private DiscountReview reviews;

    DiscountController(JdbcTemplate db) { this.db=db; }

    record Bank(String code,String name,int annualBps,int maxDays,BigDecimal ceiling) {}
    record Quote(String bank,String ticket,BigDecimal amount,int annualBps,LocalDate valueDate,
                 LocalDate maturity,long days,BigDecimal interest,BigDecimal proceeds) {}
    record Submit(String requestId,Quote quote) {}
    record Order(String applyNo,String requestId,Quote quote,String status,String instanceId,String taskId,
                 String reviewer,String decision,String opinion,LocalDateTime decidedAt) {}
    record Decision(String action,String opinion) {}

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

    private static final RowMapper<Order> ROW=(r,n)->{
                var date=r.getDate("value_date").toLocalDate();
                var maturity=r.getDate("maturity").toLocalDate();
                var amount=r.getBigDecimal("face_amount");
                var interest=r.getBigDecimal("interest");
                var q=new Quote(r.getString("bank_code"),r.getString("ticket_no"),amount,r.getInt("annual_bps"),
                    date,maturity,ChronoUnit.DAYS.between(date,maturity),interest,amount.subtract(interest));
                return new Order(r.getString("apply_no"),r.getString("request_id"),q,r.getString("status"),
                    r.getString("instance_id"),r.getString("task_id"),r.getString("reviewer"),
                    r.getString("decision"),r.getString("opinion"),r.getObject("decided_at",LocalDateTime.class));
            };

    private Optional<Order> find(Owner o,String key,boolean byRequest) {
        return db.query("SELECT * FROM discount_apply WHERE tenant_id=? AND enterprise_id=? AND "+
            (byRequest?"request_id=?":"apply_no=?"),ROW,o.tenant(),o.enterprise(),key).stream().findFirst();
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
            UPDATE discount_apply SET status='WITHDRAWING'
            WHERE tenant_id=? AND enterprise_id=? AND apply_no=? AND status='PENDING_REVIEW'
            """,o.tenant(),o.enterprise(),id.toString());
        var order=detail(user,id);
        if(order.decision()!=null || !Set.of("WITHDRAWING","RELEASING","CANCELLED").contains(order.status())) throw new ResponseStatusException(CONFLICT);
        return advance(o,order);
    }

    @GetMapping("/tasks")
    List<Order> tasks(@RequestHeader("X-Demo-User") String user,
                      @RequestParam(defaultValue="false") boolean completed,
                      @RequestParam(defaultValue="1") int page) {
        var o=InboxController.scope(user);
        if(page<1 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        String filter=completed?"status IN ('APPROVED','REJECTED','RETURNED')":"status='PENDING_REVIEW'";
        return db.query("SELECT * FROM discount_apply WHERE tenant_id=? AND enterprise_id=? AND reviewer=? AND "
            +filter+" ORDER BY updated_at DESC,apply_no LIMIT 20 OFFSET ?",ROW,o.tenant(),o.enterprise(),user,(page-1)*20);
    }

    @PostMapping("/tasks/{taskId}/decision")
    Order decide(@RequestHeader("X-Demo-User") String user,@PathVariable String taskId,@RequestBody Decision input) {
        var o=InboxController.scope(user);
        if(!taskId.matches("[0-9]{1,64}") || input.action()==null ||
            !Set.of("APPROVE","REJECT","RETURN").contains(input.action()) ||
            input.opinion()==null || input.opinion().isBlank() || input.opinion().length()>500)
            throw new ResponseStatusException(BAD_REQUEST);
        String opinion=input.opinion().strip();
        // Only one of withdrawal and a review decision can claim this task.
        db.update("""
            UPDATE discount_apply SET status='DECIDING',decision=?,opinion=?,decided_at=NOW(3)
            WHERE tenant_id=? AND enterprise_id=? AND task_id=? AND reviewer=? AND status='PENDING_REVIEW'
            """,input.action(),opinion,o.tenant(),o.enterprise(),taskId,user);
        var order=db.query("""
            SELECT * FROM discount_apply WHERE tenant_id=? AND enterprise_id=? AND task_id=? AND reviewer=?
            """,ROW,o.tenant(),o.enterprise(),taskId,user).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        if(!input.action().equals(order.decision()) || !opinion.equals(order.opinion()))
            throw new ResponseStatusException(CONFLICT);
        return advance(o,order);
    }

    private void workflow(Owner o,Order order) {
        String id=order.applyNo();
        if(order.status().equals("STARTING")) {
            var task=reviews.start(o.tenant(),o.enterprise(),id,id);
            db.update("""
                UPDATE discount_apply SET instance_id=?,task_id=?,reviewer=?,status='PENDING_REVIEW'
                WHERE apply_no=? AND status='STARTING'
                """,task.get("instanceId"),task.get("taskId"),task.get("reviewer"),id);
            return;
        }
        String next="RELEASING";
        if(order.status().equals("WITHDRAWING")) {
            reviews.cancel(o.tenant(),o.enterprise(),id,order.instanceId(),id);
        } else {
            String end=reviews.decide(o.tenant(),o.enterprise(),id,order.instanceId(),order.taskId(),
                order.reviewer(),order.decision(),id);
            String expected=Map.of("APPROVE","approved","REJECT","rejected","RETURN","returned").get(order.decision());
            if(!expected.equals(end)) throw new IllegalStateException("Review mismatch "+id);
            if(end.equals("approved")) next="APPROVED";
        }
        db.update("UPDATE discount_apply SET status=? WHERE apply_no=? AND status=?",next,id,order.status());
    }

    private Order advance(Owner o,Order order) {
        for(int i=0;i<2;i++) {
            String before=order.status();
            try {
                switch(before) {
                    case "STARTING","DECIDING","WITHDRAWING" -> workflow(o,order);
                    case "LOCKING","RELEASING" -> inventoryStep(o,order);
                    default -> { return order; }
                }
            } catch(RuntimeException e) {
                log.warn("discount applyNo={} pending {}",order.applyNo(),before,e);
                return order;
            }
            order=find(o,order.applyNo(),false).orElseThrow();
            if(before.equals(order.status())) break;
            log.info("discount applyNo={} {} -> {}",order.applyNo(),before,order.status());
        }
        return order;
    }

    private void inventoryStep(Owner o,Order order) {
        boolean release=order.status().equals("RELEASING");
        var q=order.quote();
        String result=inventory.reserve(o.tenant(),o.enterprise(),q.ticket(),order.applyNo(),q.amount().toPlainString(),
            q.maturity().toString(),q.valueDate().toString(),release);
        log.info("discount applyNo={} phase={} inventory={}",order.applyNo(),order.status(),result);
        String next=switch(result) {
            case "LOCKED" -> release?null:"STARTING";
            case "RELEASED" -> !release?null:order.decision()==null?"CANCELLED":
                ("RETURN".equals(order.decision())?"RETURNED":"REJECTED");
            case "INELIGIBLE","OCCUPIED","NOT_FOUND" -> release?null:"FAILED";
            default -> null;
        };
        if(next!=null) db.update("UPDATE discount_apply SET status=? WHERE apply_no=? AND status=?",
            next,order.applyNo(),order.status());

    }

    @Scheduled(fixedDelay=15000,initialDelay=15000)
    void recover() {
        db.query("""
            SELECT tenant_id,enterprise_id,apply_no FROM discount_apply
            WHERE status IN ('LOCKING','STARTING','DECIDING','WITHDRAWING','RELEASING') AND updated_at<NOW(3)-INTERVAL 15 SECOND
            ORDER BY updated_at LIMIT 20
            """,(r,n)->Map.entry(new Owner(r.getLong(1),r.getLong(2)),r.getString(3)))
            .forEach(row->{
                var o=row.getKey();
                if(db.update("""
                    UPDATE discount_apply SET updated_at=NOW(3) WHERE apply_no=?
                    AND status IN ('LOCKING','STARTING','DECIDING','WITHDRAWING','RELEASING') AND updated_at<NOW(3)-INTERVAL 15 SECOND
                    """,row.getValue())==1) advance(o,find(o,row.getValue(),false).orElseThrow());
            });
    }
}
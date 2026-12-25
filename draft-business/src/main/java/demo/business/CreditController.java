package demo.business;

import demo.api.CreditLimits;
import java.time.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/discount")
public class CreditController {
    @DubboReference(check=false,retries=0,timeout=5000)
    private CreditLimits limits;
    private final DiscountController orders;
    private final TradeController trade;

    CreditController(DiscountController orders,TradeController trade) {
        this.orders=orders;
        this.trade=trade;
    }

    record Change(String requestId,Long revision,String total,LocalDate expires) {}
    record Reservation(String applyNo,String bank,String amount,String state) {}

    private Owner scope(String user,String bank) {
        var o=Owner.of(user);
        if(o==null) throw new ResponseStatusException(FORBIDDEN);
        if(!bank.matches("[A-Z0-9]{1,16}")) throw new ResponseStatusException(BAD_REQUEST);
        return o;
    }

    @ExceptionHandler(RpcException.class)
    ResponseEntity<String> unavailable() {
        return ResponseEntity.status(SERVICE_UNAVAILABLE).body("Check credit status before retry");
    }

    @GetMapping("/banks/{bank}/credit")
    Map<String,String> balance(@RequestHeader("X-Demo-User") String user,@PathVariable String bank) {
        var o=scope(user,bank);
        var balance=limits.balance(o.tenant(),o.enterprise(),bank);
        if(balance.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return balance;
    }

    @GetMapping("/banks/{bank}/credit/flows")
    List<Map<String,String>> flows(@RequestHeader("X-Demo-User") String user,@PathVariable String bank,
                                   @RequestParam(defaultValue="1") int page) {
        var o=scope(user,bank);
        if(page<1 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        return limits.history(o.tenant(),o.enterprise(),bank,page);
    }

    @PostMapping("/banks/{bank}/credit")
    Map<String,String> change(@RequestHeader("X-Demo-User") String user,@PathVariable String bank,
                              @RequestBody Change c) {
        if(!"credit-admin-demo".equals(user)) throw new ResponseStatusException(FORBIDDEN);
        var o=scope("trust-demo",bank);
        if(c.requestId()==null || !c.requestId().matches("[A-Z0-9_-]{1,48}") || c.revision()==null || c.revision()<0 ||
            c.total()==null || !c.total().matches("[0-9]{1,16}([.][0-9]{1,2})?") || c.expires()==null ||
            c.expires().getYear()<1000 || c.expires().getYear()>9999) throw new ResponseStatusException(BAD_REQUEST);
        String result=limits.configure(o.tenant(),o.enterprise(),bank,c.requestId(),c.revision(),c.total(),c.expires().toString());
        if(!"CONFIGURED".equals(result)) throw new ResponseStatusException("NOT_FOUND".equals(result)?NOT_FOUND:CONFLICT,result);
        return balance("trust-demo",bank);
    }

    @GetMapping("/applications/{id}/credit")
    Reservation status(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        return reserve(user,id,false);
    }

    @PostMapping("/applications/{id}/credit")
    ResponseEntity<Reservation> freeze(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        var result=reserve(user,id,true);
        return ResponseEntity.status(switch(result.state()) {
            case "FROZEN","USED","RELEASED" -> OK;
            case "NOT_FOUND" -> NOT_FOUND;
            default -> CONFLICT;
        }).body(result);
    }

    private Reservation reserve(String user,UUID id,boolean submit) {
        var order=orders.detail(user,id);
        var q=order.quote();
        var o=scope(user,q.bank());
        String amount=q.amount().toPlainString();
        String state=limits.status(o.tenant(),o.enterprise(),q.bank(),order.applyNo());
        if(submit && "NONE".equals(state)) {
            if(!"APPROVED".equals(order.status()) || !q.maturity().isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))
                || !"SIGNED".equals(trade.agreement(user,q.bank()).status())
                || !"UPLOADED".equals(trade.status(user,id).status()))
                throw new ResponseStatusException(CONFLICT,"Approval, valid bill, agreement and documents required");
            state=limits.freeze(o.tenant(),o.enterprise(),q.bank(),order.applyNo(),amount);
        }
        return new Reservation(order.applyNo(),q.bank(),amount,state);
    }
}
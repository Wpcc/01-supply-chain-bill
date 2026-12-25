package demo.business;

import demo.api.*;
import java.time.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/discount/applications/{id}/bank")
public class BankSubmissionController {
    private final DiscountController orders;
    private final TradeController trade;
    @DubboReference(url="${inventory.url}",check=false,retries=0,timeout=5000)
    private DiscountInventory inventory;
    @DubboReference(check=false,retries=0,timeout=5000)
    private CreditLimits limits;
    @DubboReference(check=false,retries=0,timeout=15000)
    private DiscountSubmission instructions;
    @DubboReference(check=false,retries=0,timeout=5000)
    private FundingReceipts receipts;

    @GetMapping("/funding")
    Map<String,String> funding(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        var order=orders.detail(user,id);
        var o=Owner.of(user);
        return receipts.status(o.tenant(),o.enterprise(),order.applyNo());
    }

    BankSubmissionController(DiscountController orders,TradeController trade) {
        this.orders=orders;
        this.trade=trade;
    }

    @ExceptionHandler(RpcException.class)
    ResponseEntity<String> unavailable() {
        return ResponseEntity.status(SERVICE_UNAVAILABLE).body("Query bank status before retry");
    }

    @GetMapping
    Map<String,String> status(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        var order=orders.detail(user,id);
        var o=Owner.of(user);
        return instructions.status(o.tenant(),o.enterprise(),order.applyNo());
    }

    @PostMapping
    ResponseEntity<Map<String,String>> submit(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        var order=orders.detail(user,id);
        var o=Owner.of(user);
        String key=order.applyNo();
        var current=instructions.status(o.tenant(),o.enterprise(),key);
        if("ACCEPTED".equals(current.get("status"))) return ResponseEntity.ok(current);
        if("CONFLICT".equals(current.get("status"))) return ResponseEntity.status(CONFLICT).body(current);
        var q=order.quote();
        String amount=q.amount().toPlainString();
        if(!"APPROVED".equals(order.status()) || !q.maturity().isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))
            || !inventory.held(o.tenant(),o.enterprise(),key,q.ticket(),amount,q.maturity().toString())
            || !limits.held(o.tenant(),o.enterprise(),q.bank(),key,amount))
            throw new ResponseStatusException(CONFLICT,"Missing approval, active ticket lock or credit hold");
        var agreement=trade.agreement(user,q.bank());
        var evidence=trade.status(user,id);
        if(!"SIGNED".equals(agreement.status()) || !"UPLOADED".equals(evidence.status()))
            throw new ResponseStatusException(CONFLICT,"Missing bank evidence");
        Map<String,String> form=new HashMap<>();
        form.put("bank",q.bank());
        form.put("ticket",q.ticket());
        form.put("amount",amount);
        form.put("interest",q.interest().toPlainString());
        form.put("proceeds",q.proceeds().toPlainString());
        form.put("annualBps",Integer.toString(q.annualBps()));
        form.put("valueDate",q.valueDate().toString());
        form.put("maturity",q.maturity().toString());
        form.put("agreement",agreement.agreementNo());
        form.put("contract",evidence.receipts().get("CONTRACT"));
        form.put("invoice",evidence.receipts().get("INVOICE"));
        var result=instructions.submit(o.tenant(),o.enterprise(),key,form);
        return ResponseEntity.status(switch(result.get("status")) {
            case "ACCEPTED" -> OK;
            case "CONFLICT" -> CONFLICT;
            default -> ACCEPTED;
        }).body(result);
    }
}
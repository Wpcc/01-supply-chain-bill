package demo.shcpe;

import demo.api.ExchangeReceipts;
import java.math.BigDecimal;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
public class ReceiptController {
    private static final Logger log = LoggerFactory.getLogger(ReceiptController.class);
    @DubboReference(check=false,retries=0,timeout=3000)
    private ExchangeReceipts receipts;
    @Value("${DEMO_RECEIPT_TOKEN}")
    private String token;

    record Receipt(UUID requestId, UUID acceptanceNo, UUID receiptNo, String billNo,
                   String amountFen, String outcome) {}

    @PostMapping("/exchange/v1/receipts")
    public ResponseEntity<?> receive(@RequestHeader(value="X-Demo-Token",defaultValue="") String supplied,
                                    @RequestHeader("X-Trace-Id") UUID trace, @RequestBody Receipt r) {
        if (token.isBlank() || !token.equals(supplied)) throw new ResponseStatusException(FORBIDDEN);
        if (r.requestId()==null || r.acceptanceNo()==null || r.receiptNo()==null
                || r.billNo()==null || !r.billNo().matches("DEMO[0-9]{3}")
                || r.amountFen()==null || !r.amountFen().matches("[1-9][0-9]{0,19}")
                || r.outcome()==null || !Set.of("SUCCESS","FAILED").contains(r.outcome()))
            throw new ResponseStatusException(BAD_REQUEST);
        String result;
        try {
            result = receipts.record(r.requestId().toString(),r.acceptanceNo().toString(),r.receiptNo().toString(),
                    r.billNo(),new BigDecimal(r.amountFen()).movePointLeft(2).toPlainString(),r.outcome(),trace.toString());
        } catch (RuntimeException e) {
            log.warn("traceId={} receiptNo={} callback unconfirmed",trace,r.receiptNo(),e);
            result = "RETRY";
        }
        var status = switch (result) {
            case "RECORDED", "DUPLICATE" -> OK;
            case "NOT_FOUND" -> NOT_FOUND;
            case "CONFLICT" -> CONFLICT;
            default -> SERVICE_UNAVAILABLE;
        };
        log.info("traceId={} commandNo={} receiptNo={} result={}",trace,r.requestId(),r.receiptNo(),result);
        return ResponseEntity.status(status).body(Map.of("receiptNo",r.receiptNo(),"result",result));
    }
}

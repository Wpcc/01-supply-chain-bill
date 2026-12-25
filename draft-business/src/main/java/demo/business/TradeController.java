package demo.business;

import demo.api.*;
import java.io.IOException;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.rpc.RpcException;
import org.slf4j.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/discount")
public class TradeController {
    private static final Logger log=LoggerFactory.getLogger(TradeController.class);
    private final DiscountController orders;
    @DubboReference(check=false,retries=0,timeout=5000)
    private TradeDocuments docs;
    @DubboReference(check=false,retries=0,timeout=20000)
    private BankCommands commands;

    TradeController(DiscountController orders) { this.orders=orders; }

    record Sign(String bank) {}
    record Approval(String contractHash,String invoiceHash) {}
    record Agreement(String bank,String status,String agreementNo) {}
    record Result(String applyNo,String status,Map<String,String> receipts) {}

    @ExceptionHandler(RpcException.class)
    ResponseEntity<String> unavailable(RpcException ex) {
        log.warn("Trade RPC unavailable, check status before retry: code={}",ex.getCode());
        return ResponseEntity.status(SERVICE_UNAVAILABLE).body("Check status before retry");
    }

    @GetMapping("/banks/{bank}/agreement")
    Agreement agreement(@RequestHeader("X-Demo-User") String user,@PathVariable String bank) {
        return agreementFor(user,bank,false);
    }

    @PostMapping("/banks/{bank}/agreement")
    Agreement sign(@RequestHeader("X-Demo-User") String user,@PathVariable String bank,@RequestBody Sign confirm) {
        if(!bank.equals(confirm.bank())) throw new ResponseStatusException(BAD_REQUEST);
        return agreementFor(user,bank,true);
    }

    private Agreement agreementFor(String user,String bank,boolean sign) {
        if(orders.banks(user).stream().noneMatch(b->b.code().equals(bank))) throw new ResponseStatusException(FORBIDDEN);
        var o=Owner.of(user);
        String number=commands.agreement(o.tenant(),o.enterprise(),bank,sign);
        if(sign) log.info("tenant={} enterprise={} bank={} signed={}",o.tenant(),o.enterprise(),bank,number!=null);
        return new Agreement(bank,number==null?"UNSIGNED":"SIGNED",number);
    }

    private String approved(String user,UUID id) {
        var order=orders.detail(user,id);
        if(!order.status().equals("APPROVED")) throw new ResponseStatusException(CONFLICT,"Approval required");
        return order.quote().bank();
    }

    private void validateKind(String kind) {
        if(!Set.of("CONTRACT","INVOICE").contains(kind)) throw new ResponseStatusException(BAD_REQUEST);
    }

    @GetMapping("/applications/{id}/documents")
    Map<String,String> list(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        approved(user,id);
        var o=Owner.of(user);
        return docs.list(o.tenant(),o.enterprise(),id.toString());
    }

    @PostMapping("/applications/{id}/documents/{kind}")
    Map<String,String> put(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id,
                           @PathVariable String kind,@RequestParam("file") MultipartFile file) throws IOException {
        approved(user,id);
        validateKind(kind);
        if(file.getSize()>1048576) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        byte[] data=file.getBytes();
        if(!TradeContent.valid(file.getOriginalFilename(),data)) throw new ResponseStatusException(BAD_REQUEST);
        var o=Owner.of(user);
        String result=docs.put(o.tenant(),o.enterprise(),id.toString(),kind,file.getOriginalFilename(),data);
        if(!"OK".equals(result)) throw new ResponseStatusException(CONFLICT,result);
        log.info("applyNo={} kind={} stored bytes={}",id,kind,data.length);
        return docs.list(o.tenant(),o.enterprise(),id.toString());
    }

    @GetMapping("/applications/{id}/documents/{kind}")
    ResponseEntity<byte[]> download(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id,
                                    @PathVariable String kind) {
        approved(user,id);
        validateKind(kind);
        var o=Owner.of(user);
        byte[] content=docs.read(o.tenant(),o.enterprise(),id.toString(),kind);
        if(content==null) throw new ResponseStatusException(NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header("Content-Disposition","attachment; filename="+kind+".bin")
            .header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noStore()).body(content);
    }

    @GetMapping("/applications/{id}/trade")
    Result status(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id) {
        return process(user,id,null);
    }

    @PostMapping("/applications/{id}/trade")
    Result submit(@RequestHeader("X-Demo-User") String user,@PathVariable UUID id,@RequestBody Approval body) {
        return process(user,id,body);
    }

    private Result process(String user,UUID id,Approval body) {
        var bank=approved(user,id);
        var o=Owner.of(user);
        if(body!=null) {
            if(agreementFor(user,bank,false).agreementNo()==null) throw new ResponseStatusException(CONFLICT,"Unsigned");
            String result=docs.freeze(o.tenant(),o.enterprise(),id.toString(),body.contractHash(),body.invoiceHash());
            if(!"OK".equals(result)) throw new ResponseStatusException(CONFLICT,result);
            log.info("applyNo={} bank={} documents frozen",id,bank);
        }
        var receipts=commands.receipts(o.tenant(),o.enterprise(),bank,id.toString(),body!=null);
        String state=switch(receipts.size()) {
            case 2 -> "UPLOADED";
            case 1 -> "PARTIAL";
            default -> "NOT_UPLOADED";
        };
        return new Result(id.toString(),state,receipts);
    }
}
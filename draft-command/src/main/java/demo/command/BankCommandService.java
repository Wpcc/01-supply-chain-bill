package demo.command;

import demo.api.*;
import java.util.*;
import org.apache.dubbo.config.annotation.*;
import org.slf4j.*;

@DubboService
public class BankCommandService implements BankCommands {
    private static final Logger log=LoggerFactory.getLogger(BankCommandService.class);
    @DubboReference(check=false,retries=0,timeout=5000)
    private BankChannel channel;
    @DubboReference(check=false,retries=0,timeout=5000)
    private TradeDocuments docs;

    public String agreement(long t,long e,String bank,boolean sign) {
        String current=channel.agreement(t,e,bank,false);
        if(current==null && sign) current=channel.agreement(t,e,bank,true);
        return current;
    }

    public Map<String,String> receipts(long t,long e,String bank,String id,boolean send) {
        Map<String,String> result=new HashMap<>();
        var files=send?docs.list(t,e,id):Map.<String,String>of();
        if(send && !"FROZEN".equals(files.get("state"))) throw new IllegalStateException("Draft documents");
        for(String kind:List.of("CONTRACT","INVOICE")) {
            String receipt=channel.receipt(t,e,bank,id,kind);
            if(receipt==null && send) {
                receipt=channel.upload(t,e,bank,id,kind,files.get(kind+"Hash"),docs.read(t,e,id,kind));
                log.info("applyNo={} bank={} kind={} uploaded",id,bank,kind);
            }
            if(receipt!=null) result.put(kind,receipt);
        }
        return result;
    }
}
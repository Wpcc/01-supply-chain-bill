package demo.api;

import java.util.Map;

public interface FundingReceipts {
    boolean notifyResult(String acceptance,String receipt);
    Map<String,String> status(long tenant,long enterprise,String application);
}
package demo.api;

import java.util.List;
import java.util.Map;

public interface CreditLimits {
    Map<String,String> balance(long tenant,long enterprise,String bank);
    List<Map<String,String>> history(long tenant,long enterprise,String bank,int page);
    String configure(long tenant,long enterprise,String bank,String requestId,long revision,String total,String expires);
    boolean held(long tenant,long enterprise,String bank,String application,String amount);
    boolean settled(long tenant,long enterprise,String bank,String application,String receipt,String amount,String state);
    String status(long tenant,long enterprise,String bank,String application);
    String freeze(long tenant,long enterprise,String bank,String application,String amount);
    // Called only for a definitive bank outcome, never for an unknown response.
    String settle(long tenant,long enterprise,String bank,String application,String receipt,boolean funded);
}
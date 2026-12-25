package demo.api;

import java.util.Map;
import java.util.TreeMap;
import java.nio.charset.StandardCharsets;

public interface DiscountBank {
    Map<String,String> accept(long tenant,long enterprise,String application,String instruction,Map<String,String> form);
    // Empty is an authoritative miss. An exception is an unknown outcome.
    Map<String,String> lookup(long tenant,long enterprise,String application);

    static String fingerprint(Map<String,String> form) {
        var data=new StringBuilder();
        new TreeMap<>(form).forEach((k,v)->data.append(k.length()).append(':').append(k)
            .append(v.length()).append(':').append(v));
        return TradeContent.digest(data.toString().getBytes(StandardCharsets.UTF_8));
    }
}
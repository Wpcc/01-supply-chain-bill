package demo.api;

import java.util.Map;

public interface DiscountSubmission {
    Map<String,String> submit(long tenant,long enterprise,String application,Map<String,String> form);
    Map<String,String> status(long tenant,long enterprise,String application);
}
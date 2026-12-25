package demo.api;

import java.util.Map;

public interface DiscountInventory {
    boolean held(long tenant,long enterprise,String application,String ticket,String amount,String maturity);
    Map<String,String> inspect(long tenant,long enterprise,String ticket);
    String reserve(long tenant,long enterprise,String ticket,String applyNo,String amount,
                   String maturity,String valueDate,boolean release);
}
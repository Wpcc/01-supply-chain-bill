package demo.api;

public interface DiscountPosting {
    String post(long tenant,long enterprise,String application,String ticket,String amount,String receipt,String outcome);
}
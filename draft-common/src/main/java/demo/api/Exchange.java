package demo.api;

public interface Exchange {
    java.util.Map<String,String> lookup(String commandNo, String traceId);
    String respond(String commandNo, String returnNo, String decision, String traceId);
    String submit(String commandNo, String ticket, String amount, String traceId);
}

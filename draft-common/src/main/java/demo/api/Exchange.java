package demo.api;

public interface Exchange {
    java.util.Map<String,String> lookup(String commandNo, String traceId);
    String submit(String commandNo, String ticket, String amount, String traceId);
}

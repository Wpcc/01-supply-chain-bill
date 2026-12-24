package demo.api;

public interface Exchange {
    String submit(String commandNo, String ticket, String amount, String traceId);
}

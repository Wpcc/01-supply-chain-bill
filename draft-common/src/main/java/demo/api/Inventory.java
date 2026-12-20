package demo.api;

public interface Inventory {
    String status(long tenantId, long enterpriseId, String ticket, String traceId);
}

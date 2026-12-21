package demo.api;

public interface Inventory {
    String status(long tenantId, long enterpriseId, String ticket, String traceId);

    String reserve(long tenantId, long enterpriseId, String ticket, String ref,
                   String purpose, boolean release, String traceId);
}


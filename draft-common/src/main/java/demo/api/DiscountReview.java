package demo.api;

import java.util.Map;

public interface DiscountReview {
    Map<String,String> start(long tenant, long enterprise, String applyNo, String traceId);
    String decide(long tenant, long enterprise, String applyNo, String instanceId, String taskId,
                  String reviewer, String action, String traceId);
    void cancel(long tenant, long enterprise, String applyNo, String instanceId, String traceId);
}
package demo.api;

import java.util.Map;

public interface TrustReview {
    Map<String,String> start(long tenant, long enterprise, String applyNo, String traceId);
    void cancel(long tenant, long enterprise, String applyNo, String instanceId, String traceId);
}
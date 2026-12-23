package demo.api;

import java.util.List;
import java.util.Map;

public interface TrustCommands {
    List<Map<String,String>> list(long tenant, long enterprise, String applyNo, String traceId);
}

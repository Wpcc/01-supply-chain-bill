package demo.api;

import java.util.List;
import java.util.Map;

public interface TrustCommands {
    String respond(long tenant, long enterprise, String applyNo, String commandNo, String returnNo,
                   String decision, String traceId);
    Map<String,String> dispatch(long tenant, long enterprise, String applyNo, String commandNo, String traceId);
    List<Map<String,String>> prepare(long tenant, long enterprise, String applyNo,
                                    Map<String,String> amounts, String traceId);
    List<Map<String,String>> list(long tenant, long enterprise, String applyNo, String traceId);
}

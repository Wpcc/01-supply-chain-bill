package demo.api;

import java.util.List;
import java.util.Map;

public interface TrustInventory {
    // "result" holds the batch outcome. Ticket keys carry decimal face amounts.
    Map<String,String> process(long tenant, long enterprise, String applyNo, String date,
                               List<String> tickets, boolean release, String traceId);
}
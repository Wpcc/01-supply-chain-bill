package demo.api;

import java.util.List;
import java.util.Map;

public interface ReviewInbox {
    List<Map<String,String>> tasks(long tenant, long enterprise, String reviewer, boolean completed,
                                   int offset, int limit, String trace);
    List<Map<String,String>> timeline(long tenant, long enterprise, String reviewer, String application,
                                      String instance, String task, String trace);
}
package demo.api;

import java.util.Map;

/** Development-only review exercises, isolated from trust applications. */
public interface ReviewLab {
    Map<String,String> execute(String reference, String action, String traceId);
}
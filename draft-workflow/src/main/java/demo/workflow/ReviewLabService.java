package demo.workflow;

import demo.api.ReviewLab;
import java.util.*;
import org.activiti.engine.ProcessEngine;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;

@DubboService
public class ReviewLabService implements ReviewLab {
    private static final Logger log = LoggerFactory.getLogger(ReviewLabService.class);
    private static final Map<String,String> ENDS = Map.of(
            "APPROVE","approved", "REJECT","rejected", "RETURN","returned");
    private final ProcessEngine engine;

    public ReviewLabService(ProcessEngine engine) { this.engine = engine; }

    // Only serializes the single-node lab. Cluster-wide deduplication belongs to the business integration.
    @Override
    public synchronized Map<String,String> execute(String reference, String action, String traceId) {
        if (!reference.matches("[A-Z0-9_-]{1,48}") ||
                !(ENDS.containsKey(action) || "START".equals(action) || "GET".equals(action))) {
            return Map.of("status","INVALID");
        }
        String key = "RPC-LAB-" + reference;
        log.info("traceId={} key={} action={}",traceId,key,action);
        var history = engine.getHistoryService();
        var process = history.createHistoricProcessInstanceQuery().processInstanceBusinessKey(key).singleResult();
        if (process == null) {
            if (!"START".equals(action)) return Map.of("status","NOT_FOUND");
            engine.getRuntimeService().startProcessInstanceByKey("trustTransfer",key,Map.of("reviewer","lab-reviewer"));
            process = history.createHistoricProcessInstanceQuery().processInstanceBusinessKey(key).singleResult();
        }
        String id = process.getId();
        if (process.getEndTime() == null) {
            var tasks = engine.getTaskService();
            var task = tasks.createTaskQuery().processInstanceId(id).taskAssignee("lab-reviewer").singleResult();
            if (!ENDS.containsKey(action)) {
                return Map.of("status","PENDING","instanceId",id,"taskId",task.getId(),"businessKey",key);
            }
            tasks.complete(task.getId(),Map.of("outcome",action));
            process = history.createHistoricProcessInstanceQuery().processInstanceId(id).singleResult();
        }
        String end = process.getEndActivityId();
        String state = ENDS.containsKey(action) && !ENDS.get(action).equals(end) ? "CONFLICT" : "FINISHED";
        long done = history.createHistoricTaskInstanceQuery().processInstanceId(id).finished().count();
        return Map.of("status",state,"instanceId",id,"businessKey",key,"end",end,"completedTasks",Long.toString(done));
    }
}
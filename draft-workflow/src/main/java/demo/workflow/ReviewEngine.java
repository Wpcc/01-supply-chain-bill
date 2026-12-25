package demo.workflow;


import java.sql.*;
import java.util.*;
import java.util.function.Supplier;
import org.activiti.engine.ProcessEngine;

import org.slf4j.*;

public abstract class ReviewEngine {
    private static final Logger log = LoggerFactory.getLogger(ReviewEngine.class);
    private final String scope, definition;
    private final ProcessEngine engine;

    protected ReviewEngine(ProcessEngine engine,String scope,String definition) {
        this.engine=engine;
        this.scope=scope;
        this.definition=definition;
    }

    private String key(long tenant, long enterprise, String no) {
        if (tenant <= 0 || enterprise <= 0 || !UUID.fromString(no).toString().equals(no))
            throw new IllegalArgumentException("Invalid application");
        return scope + ":" + tenant + ":" + enterprise + ":" + no;
    }

    // Dedicated MySQL session: close releases the advisory lock even on exceptions.
    private <T> T serialized(String no, Supplier<T> operation) {
        var cfg = engine.getProcessEngineConfiguration();
        try (var db = DriverManager.getConnection(cfg.getJdbcUrl(),cfg.getJdbcUsername(),cfg.getJdbcPassword());
             var lock = db.prepareStatement("SELECT GET_LOCK(?, 2)")) {
            lock.setString(1,"draft:" + scope.toLowerCase(Locale.ROOT) + ":" + no);
            try (var result = lock.executeQuery()) {
                if (!result.next() || result.getInt(1)!=1) throw new IllegalStateException("Review busy");
            }
            return operation.get();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot coordinate review",e);
        }
    }

    public Map<String,String> start(long tenant, long enterprise, String no, String trace) {
        String key = key(tenant,enterprise,no);
        return serialized(no, () -> {
            var existing = engine.getHistoryService().createHistoricProcessInstanceQuery()
                    .processInstanceBusinessKey(key).singleResult();
            String reviewer = "reviewer-" + tenant + "-" + enterprise;
            String id;
            if (existing == null) {
                id = engine.getRuntimeService().startProcessInstanceByKey(definition,key,
                        Map.of("reviewer",reviewer,"applyNo",no,"tenantId",tenant,"enterpriseId",enterprise)).getId();
            } else {
                if (existing.getEndTime()!=null) throw new IllegalStateException("Review already closed");
                id = existing.getId();
            }
            var task = engine.getTaskService().createTaskQuery().processInstanceId(id)
                    .taskAssignee(reviewer).singleResult();
            if (task == null) throw new IllegalStateException("Missing review task");
            log.info("traceId={} applyNo={} instanceId={} taskId={}",trace,no,id,task.getId());
            return Map.of("instanceId",id,"taskId",task.getId(),"reviewer",reviewer);
        });
    }

    public String decide(long tenant, long enterprise, String no, String id, String taskId,
                         String reviewer, String action, String trace) {
        String key = key(tenant,enterprise,no);
        if (!("reviewer-" + tenant + "-" + enterprise).equals(reviewer))
            throw new IllegalArgumentException("Wrong reviewer");
        String end = serialized(no, () -> complete(key,id,taskId,reviewer,action));
        log.info("traceId={} applyNo={} taskId={} end={}",trace,no,taskId,end);
        return end;
    }

    String complete(String key, String id, String taskId, String reviewer, String action) {
        String expected = Map.of("APPROVE","approved","REJECT","rejected","RETURN","returned").get(action);
        if (expected == null) throw new IllegalArgumentException("Invalid decision");
        var history = engine.getHistoryService();
        var process = history.createHistoricProcessInstanceQuery().processInstanceBusinessKey(key)
                .processInstanceId(id).singleResult();
        var task = history.createHistoricTaskInstanceQuery().taskId(taskId).processInstanceId(id).singleResult();
        if (process == null || task == null || !reviewer.equals(task.getAssignee())
                || !"review".equals(task.getTaskDefinitionKey()))
            throw new IllegalStateException("Review mismatch");
        if (process.getEndTime() == null) {
            engine.getTaskService().complete(taskId,Map.of("outcome",action));
            process = history.createHistoricProcessInstanceQuery().processInstanceId(id).singleResult();
        }
        // A timeout can hide a successful completion. Only accept the same terminal event.
        if (process.getDeleteReason()!=null || !expected.equals(process.getEndActivityId()))
            throw new IllegalStateException("Conflicting review outcome");
        return expected;
    }

    public void cancel(long tenant, long enterprise, String no, String id, String trace) {
        String key = key(tenant,enterprise,no);
        serialized(no, () -> {
            var history = engine.getHistoryService().createHistoricProcessInstanceQuery()
                    .processInstanceBusinessKey(key).singleResult();
            if (history == null || !history.getId().equals(id)) throw new IllegalStateException("Review mismatch");
            if (history.getEndTime()==null) engine.getRuntimeService().deleteProcessInstance(id,(scope + "_WITHDRAWN"));
            else if (!(scope + "_WITHDRAWN").equals(history.getDeleteReason())) throw new IllegalStateException("Already decided");
            log.info("traceId={} applyNo={} cancelled={}",trace,no,id);
            return null;
        });
    }
}
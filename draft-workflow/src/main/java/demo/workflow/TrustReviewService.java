package demo.workflow;

import demo.api.TrustReview;
import java.sql.*;
import java.util.*;
import java.util.function.Supplier;
import org.activiti.engine.ProcessEngine;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;

@DubboService
public class TrustReviewService implements TrustReview {
    private static final Logger log = LoggerFactory.getLogger(TrustReviewService.class);
    private static final String CANCELLED = "TRUST_WITHDRAWN";
    private final ProcessEngine engine;

    public TrustReviewService(ProcessEngine engine) { this.engine = engine; }

    private String key(long tenant, long enterprise, String no) {
        if (tenant <= 0 || enterprise <= 0 || !UUID.fromString(no).toString().equals(no))
            throw new IllegalArgumentException("Invalid application");
        return "TRUST:" + tenant + ":" + enterprise + ":" + no;
    }

    // Dedicated MySQL session: close releases the advisory lock even on exceptions.
    private <T> T serialized(String no, Supplier<T> operation) {
        var cfg = engine.getProcessEngineConfiguration();
        try (var db = DriverManager.getConnection(cfg.getJdbcUrl(),cfg.getJdbcUsername(),cfg.getJdbcPassword());
             var lock = db.prepareStatement("SELECT GET_LOCK(?, 2)")) {
            lock.setString(1,"draft:trust:" + no);
            try (var result = lock.executeQuery()) {
                if (!result.next() || result.getInt(1)!=1) throw new IllegalStateException("Review busy");
            }
            return operation.get();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot coordinate review",e);
        }
    }

    @Override
    public Map<String,String> start(long tenant, long enterprise, String no, String trace) {
        String key = key(tenant,enterprise,no);
        return serialized(no, () -> {
            var existing = engine.getHistoryService().createHistoricProcessInstanceQuery()
                    .processInstanceBusinessKey(key).singleResult();
            String reviewer = "reviewer-" + tenant + "-" + enterprise;
            String id;
            if (existing == null) {
                id = engine.getRuntimeService().startProcessInstanceByKey("trustTransfer",key,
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

    @Override
    public void cancel(long tenant, long enterprise, String no, String id, String trace) {
        String key = key(tenant,enterprise,no);
        serialized(no, () -> {
            var history = engine.getHistoryService().createHistoricProcessInstanceQuery()
                    .processInstanceBusinessKey(key).singleResult();
            if (history == null || !history.getId().equals(id)) throw new IllegalStateException("Review mismatch");
            if (history.getEndTime()==null) engine.getRuntimeService().deleteProcessInstance(id,CANCELLED);
            else if (!CANCELLED.equals(history.getDeleteReason())) throw new IllegalStateException("Already decided");
            log.info("traceId={} applyNo={} cancelled={}",trace,no,id);
            return null;
        });
    }
}
package demo.workflow;

import demo.api.ReviewInbox;
import java.sql.*;
import java.util.*;
import org.activiti.engine.ProcessEngine;
import org.apache.dubbo.config.annotation.DubboService;
import org.slf4j.*;

@DubboService
public class ReviewInboxService implements ReviewInbox {
    private static final Logger log = LoggerFactory.getLogger(ReviewInboxService.class);
    private final ProcessEngine engine;

    public ReviewInboxService(ProcessEngine engine) { this.engine = engine; }

    private String prefix(long tenant, long enterprise) {
        if (tenant <= 0 || enterprise <= 0) throw new IllegalArgumentException("Invalid scope");
        return "TRUST:" + tenant + ":" + enterprise + ":";
    }

    @Override
    public List<Map<String,String>> tasks(long tenant, long enterprise, String reviewer, boolean completed,
                                          int offset, int limit, String trace) {
        if (offset < 0 || limit < 1 || limit > 101) throw new IllegalArgumentException("Invalid page");
        String scope = prefix(tenant,enterprise);
        String predicate = completed
                ? "p.END_TIME_ IS NOT NULL AND p.DELETE_REASON_ IS NULL AND p.END_ACT_ID_ IN ('approved','rejected','returned') AND t.END_TIME_ IS NOT NULL"
                : "p.END_TIME_ IS NULL AND t.END_TIME_ IS NULL AND EXISTS (SELECT 1 FROM ACT_RU_TASK r WHERE r.ID_=t.ID_ AND r.ASSIGNEE_=t.ASSIGNEE_)";
        String sql = """
            SELECT p.BUSINESS_KEY_,t.ID_,t.PROC_INST_ID_,t.START_TIME_,t.END_TIME_,p.END_ACT_ID_
            FROM ACT_HI_TASKINST t JOIN ACT_HI_PROCINST p ON p.PROC_INST_ID_=t.PROC_INST_ID_
            WHERE t.ASSIGNEE_=? AND p.BUSINESS_KEY_ LIKE ? AND t.TASK_DEF_KEY_='review' AND
            """ + predicate + " ORDER BY " + (completed ? "t.END_TIME_" : "t.START_TIME_") + " DESC,t.ID_ DESC LIMIT ? OFFSET ?";
        var rows = new ArrayList<Map<String,String>>();
        try (var db = engine.getProcessEngineConfiguration().getDataSource().getConnection();
             var st = db.prepareStatement(sql)) {
            st.setString(1,reviewer);
            st.setString(2,scope+"%");
            st.setInt(3,limit);
            st.setInt(4,offset);
            try (var rs = st.executeQuery()) {
                while (rs.next()) {
                    Map<String,String> row = new HashMap<>();
                    row.put("applyNo",rs.getString(1).substring(scope.length()));
                    row.put("taskId",rs.getString(2));
                    row.put("instanceId",rs.getString(3));
                    row.put("startedAt",rs.getTimestamp(4).toInstant().toString());
                    row.put("outcome",completed ? rs.getString(6) : "pending");
                    if (completed) row.put("endedAt",rs.getTimestamp(5).toInstant().toString());
                    rows.add(row);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Review search failed",e);
        }
        log.info("traceId={} reviewer={} completed={} rows={}",trace,reviewer,completed,rows.size());
        return rows;
    }

    @Override
    public List<Map<String,String>> timeline(long tenant, long enterprise, String reviewer, String application,
                                             String instance, String task, String trace) {
        var history = engine.getHistoryService();
        var process = history.createHistoricProcessInstanceQuery().processInstanceId(instance).singleResult();
        if (process == null || !(prefix(tenant,enterprise)+application).equals(process.getBusinessKey())
                || history.createHistoricTaskInstanceQuery().processInstanceId(instance).taskId(task)
                    .taskAssignee(reviewer).count()!=1) return new ArrayList<>();
        var events = new ArrayList<Map<String,String>>();
        for (var step : history.createHistoricActivityInstanceQuery().processInstanceId(instance)
                .orderByHistoricActivityInstanceStartTime().asc().orderByHistoricActivityInstanceId().asc().list()) {
            Map<String,String> event = new HashMap<>();
            event.put("node",step.getActivityId());
            event.put("startedAt",step.getStartTime().toInstant().toString());
            if (step.getAssignee()!=null) event.put("assignee",step.getAssignee());
            if (step.getEndTime()!=null) event.put("endedAt",step.getEndTime().toInstant().toString());
            events.add(event);
        }
        if ("TRUST_WITHDRAWN".equals(process.getDeleteReason())) {
            events.add(new HashMap<>(Map.of("node","withdrawn","endedAt",process.getEndTime().toInstant().toString())));
        }
        log.info("traceId={} taskId={} events={}",trace,task,events.size());
        return events;
    }
}
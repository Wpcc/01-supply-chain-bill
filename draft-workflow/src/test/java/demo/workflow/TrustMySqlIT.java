package demo.workflow;

import java.sql.*;
import java.util.*;
import org.activiti.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit local integration exercise. Never run by the default Surefire test patterns. */
class TrustMySqlIT {
    private static int count(Connection db, String query, String id) throws SQLException {
        try (var st = db.prepareStatement(query)) {
            st.setString(1, id);
            try (var rows = st.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private void snapshot(Connection db, String id, String phase, int active, int finished) throws SQLException {
        int tasks = count(db,"SELECT COUNT(*) FROM ACT_RU_TASK WHERE PROC_INST_ID_=?",id);
        int executions = count(db,"SELECT COUNT(*) FROM ACT_RU_EXECUTION WHERE PROC_INST_ID_=?",id);
        int history = count(db,"SELECT COUNT(*) FROM ACT_HI_TASKINST WHERE PROC_INST_ID_=?",id);
        int closed = count(db,"SELECT COUNT(*) FROM ACT_HI_TASKINST WHERE PROC_INST_ID_=? AND END_TIME_ IS NOT NULL",id);
        int ended = count(db,"SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE PROC_INST_ID_=? AND END_TIME_ IS NOT NULL",id);
        System.out.printf("phase=%s executions=%d tasks=%d history=%d closed=%d ended=%d%n",
                phase,executions,tasks,history,closed,ended);
        assertEquals(active,tasks);
        assertEquals(active > 0,executions > 0);
        assertEquals(active + finished,history);
        assertEquals(finished,closed);
        assertEquals(finished,ended);
    }

    @Test
    void persistReviewAcrossRestart() throws Exception {
        var env = System.getenv();
        String host = env.getOrDefault("MYSQL_HOST","127.0.0.1");
        assertTrue(Set.of("localhost","127.0.0.1").contains(host));
        assertEquals("3306",env.getOrDefault("MYSQL_PORT","3306"));
        String base = "jdbc:mysql://" + host + ":3306/";
        String url = base + "draft_workflow?nullCatalogMeansCurrent=true&connectTimeout=3000";
        String user = env.get("MYSQL_USERNAME"), pass = env.get("MYSQL_PASSWORD");
        try (var admin = DriverManager.getConnection(base,user,pass); var st = admin.createStatement()) {
            st.execute("CREATE DATABASE IF NOT EXISTS draft_workflow CHARACTER SET utf8mb4");
        }
        try (var db = DriverManager.getConnection(url,user,pass)) {
            int tables = count(db,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=?","draft_workflow");
            var config = ProcessEngineConfiguration.createStandaloneProcessEngineConfiguration()
                    .setJdbcDriver("com.mysql.cj.jdbc.Driver").setJdbcUrl(url)
                    .setJdbcUsername(user).setJdbcPassword(pass).setAsyncExecutorActivate(false)
                    .setDatabaseSchemaUpdate(tables == 0 ? "true" : "false");
            String key = "LAB-" + UUID.randomUUID();
            String id;
            var engine = config.buildProcessEngine();
            try {
                var repo = engine.getRepositoryService();
                repo.createDeployment().name("trust-review-lab").enableDuplicateFiltering()
                        .addClasspathResource("processes/trust.bpmn20.xml").deploy();
                var definition = repo.createProcessDefinitionQuery().processDefinitionKey("trustTransfer")
                        .latestVersion().singleResult();
                assertNotNull(definition);
                System.out.printf("businessKey=%s definition=%s tables=%d%n",key,definition.getId(),
                        count(db,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=?","draft_workflow"));
                assertEquals(0,count(db,"SELECT COUNT(*) FROM ACT_HI_PROCINST WHERE BUSINESS_KEY_=?",key));
                var instance = engine.getRuntimeService().startProcessInstanceById(definition.getId(),key,
                        Map.of("reviewer","lab-reviewer"));
                id = instance.getId();
                System.out.println("processInstanceId=" + id);
                snapshot(db,id,"pending",1,0);
            } finally { engine.close(); }

            var reopened = ProcessEngineConfiguration.createStandaloneProcessEngineConfiguration()
                    .setJdbcDriver("com.mysql.cj.jdbc.Driver").setJdbcUrl(url)
                    .setJdbcUsername(user).setJdbcPassword(pass).setAsyncExecutorActivate(false)
                    .setDatabaseSchemaUpdate("false").buildProcessEngine();
            try {
                snapshot(db,id,"restarted",1,0);
                var tasks = reopened.getTaskService();
                var task = tasks.createTaskQuery().processInstanceId(id).taskAssignee("lab-reviewer").singleResult();
                assertNotNull(task);
                tasks.complete(task.getId(),Map.of("outcome","APPROVE"));
                snapshot(db,id,"approved",0,1);
                assertEquals("approved",reopened.getHistoryService().createHistoricProcessInstanceQuery()
                        .processInstanceId(id).singleResult().getEndActivityId());
            } finally { reopened.close(); }
        }
    }
}

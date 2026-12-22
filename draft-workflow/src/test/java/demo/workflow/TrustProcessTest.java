package demo.workflow;

import java.util.Map;
import org.activiti.engine.ProcessEngineConfiguration;
import org.activiti.engine.ProcessEngine;
import org.activiti.engine.ActivitiException;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes=TrustProcessTest.Config.class, webEnvironment=SpringBootTest.WebEnvironment.NONE)
class TrustProcessTest {
    @SpringBootConfiguration
    static class Config {
        @Bean(destroyMethod="close")
        ProcessEngine processEngine() {
            return ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:review;MODE=LEGACY;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE")
                .setDatabaseSchemaUpdate("true").setAsyncExecutorActivate(false).buildProcessEngine();
        }
    }

    @Autowired ProcessEngine engine;

    @Test
    void reviewRoutesAndHistory() {
        engine.getRepositoryService().createDeployment()
                .addClasspathResource("processes/trust.bpmn20.xml").deploy();
        var tasks = engine.getTaskService();
        Map.of("APPROVE","approved","REJECT","rejected","RETURN","returned").forEach((action, end) -> {
            var run = engine.getRuntimeService().startProcessInstanceByKey("trustTransfer",
                    "TEST-" + action, Map.of("reviewer","reviewer-1"));
            var task = tasks.createTaskQuery().processInstanceId(run.getId())
                    .taskAssignee("reviewer-1").singleResult();
            assertNotNull(task);
            if ("APPROVE".equals(action)) {
                assertThrows(ActivitiException.class, () ->
                        tasks.complete(task.getId(), Map.of("outcome","INVALID")));
                assertEquals(1, tasks.createTaskQuery().taskId(task.getId()).count());
            }
            tasks.complete(task.getId(), Map.of("outcome",action));
            assertThrows(ActivitiException.class, () -> tasks.complete(task.getId()));
            var history = engine.getHistoryService();
            assertEquals(1, history.createHistoricTaskInstanceQuery().taskId(task.getId()).finished().count());
            assertEquals(end, history.createHistoricProcessInstanceQuery()
                    .processInstanceId(run.getId()).finished().singleResult().getEndActivityId());
        });

    }
}

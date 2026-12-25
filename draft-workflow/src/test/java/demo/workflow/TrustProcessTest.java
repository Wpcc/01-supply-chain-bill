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
    void discountRoutesAreIsolatedAndReplaySafe() {
        engine.getRepositoryService().createDeployment()
                .addClasspathResource("processes/discount.bpmn20.xml").deploy();
        var service=new DiscountReviewService(engine);
        Map.of("APPROVE","approved","REJECT","rejected","RETURN","returned").forEach((action,end)->{
            String key="DISCOUNT:1:101:"+action;
            var run=engine.getRuntimeService().startProcessInstanceByKey("bankDiscount",key,Map.of("reviewer","r"));
            var task=engine.getTaskService().createTaskQuery().processInstanceId(run.getId()).singleResult();
            assertThrows(IllegalStateException.class,()->service.complete("TRUST:1:101:"+action,
                    run.getId(),task.getId(),"r",action));
            for(int i=0;i<2;i++) assertEquals(end,service.complete(key,run.getId(),task.getId(),"r",action));
            assertThrows(IllegalStateException.class,()->service.complete(key,run.getId(),task.getId(),"r",
                    action.equals("RETURN")?"APPROVE":"RETURN"));
        });
    }

    @Test
    void reviewRoutesAndHistory() {
        engine.getRepositoryService().createDeployment()
                .addClasspathResource("processes/trust.bpmn20.xml").deploy();
        var tasks = engine.getTaskService();
        var inbox = new ReviewInboxService(engine);
        Map.of("APPROVE","approved","REJECT","rejected","RETURN","returned").forEach((action, end) -> {
            var run = engine.getRuntimeService().startProcessInstanceByKey("trustTransfer",
                    "TRUST:1:101:" + action, Map.of("reviewer","reviewer-1"));
            var task = tasks.createTaskQuery().processInstanceId(run.getId())
                    .taskAssignee("reviewer-1").singleResult();
            assertNotNull(task);
            assertEquals(1, inbox.tasks(1,101,"reviewer-1",false,0,20,"test").size());
            assertTrue(inbox.tasks(2,101,"reviewer-1",false,0,20,"test").isEmpty());
            assertTrue(inbox.tasks(1,101,"other",false,0,20,"test").isEmpty());
            if ("APPROVE".equals(action)) {
                assertThrows(ActivitiException.class, () ->
                        tasks.complete(task.getId(), Map.of("outcome","INVALID")));
                assertEquals(1, tasks.createTaskQuery().taskId(task.getId()).count());
            }
            var reviews = new TrustReviewService(engine);
            String key = "TRUST:1:101:" + action;
            assertThrows(IllegalStateException.class, () ->
                    reviews.complete(key,run.getId(),task.getId(),"other",action));
            for (int i=0;i<2;i++)
                assertEquals(end,reviews.complete(key,run.getId(),task.getId(),"reviewer-1",action));
            assertThrows(IllegalStateException.class, () -> reviews.complete(key,run.getId(),task.getId(),
                    "reviewer-1","APPROVE".equals(action) ? "RETURN" : "APPROVE"));
            assertThrows(ActivitiException.class, () -> tasks.complete(task.getId()));
            var history = engine.getHistoryService();
            assertTrue(inbox.tasks(1,101,"reviewer-1",false,0,20,"test").isEmpty());
            assertTrue(inbox.tasks(1,101,"reviewer-1",true,0,20,"test").stream()
                    .anyMatch(row -> task.getId().equals(row.get("taskId")) && end.equals(row.get("outcome"))));
            assertFalse(inbox.timeline(1,101,"reviewer-1",action,run.getId(),task.getId(),"test").isEmpty());
            assertEquals(1, history.createHistoricTaskInstanceQuery().taskId(task.getId()).finished().count());
            assertEquals(end, history.createHistoricProcessInstanceQuery()
                    .processInstanceId(run.getId()).finished().singleResult().getEndActivityId());
        });

    }
}

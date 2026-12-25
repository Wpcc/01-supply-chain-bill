package demo.workflow;

import org.activiti.engine.ProcessEngine;
import org.activiti.engine.ProcessEngineConfiguration;
import org.apache.dubbo.config.spring.context.annotation.EnableDubbo;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@EnableDubbo
@SpringBootApplication
public class WorkflowApplication {
    public static void main(String[] args) {
        SpringApplication.run(WorkflowApplication.class, args);
    }

    @Bean(destroyMethod="close")
    ProcessEngine engine(Environment env) {
        String url = "jdbc:mysql://" + env.getProperty("MYSQL_HOST","127.0.0.1") + ":"
                + env.getProperty("MYSQL_PORT","3306") + "/draft_workflow?nullCatalogMeansCurrent=true&connectTimeout=3000";
        ProcessEngine engine = ProcessEngineConfiguration.createStandaloneProcessEngineConfiguration()
                .setJdbcDriver("com.mysql.cj.jdbc.Driver").setJdbcUrl(url)
                .setJdbcUsername(env.getRequiredProperty("MYSQL_USERNAME"))
                .setJdbcPassword(env.getRequiredProperty("MYSQL_PASSWORD"))
                .setDatabaseSchemaUpdate("false").setAsyncExecutorActivate(false).buildProcessEngine();
        engine.getRepositoryService().createDeployment().name("trust-review-lab")
                .enableDuplicateFiltering().addClasspathResource("processes/trust.bpmn20.xml").deploy();
        engine.getRepositoryService().createDeployment().name("bank-discount-review")
                .enableDuplicateFiltering().addClasspathResource("processes/discount.bpmn20.xml").deploy();
        return engine;
    }
}
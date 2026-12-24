package demo.business;

import demo.business.TrustApplications.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(SettlementBatchTest.Config.class)
class SettlementBatchTest {
    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean DataSource source() {
            return new DriverManagerDataSource("jdbc:h2:mem:settlement;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        }
        @Bean DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }
        @Bean JdbcTemplate db(DataSource source) { return new JdbcTemplate(source); }
        @Bean TrustApplications forms(JdbcTemplate db) { return new TrustApplications(db); }
    }

    @Autowired JdbcTemplate db;
    @Autowired TrustApplications forms;
    private final Owner owner = new Owner(901,90101);
    private final String no = id();
    private String id() { return UUID.randomUUID().toString(); }

    @BeforeEach
    void seed() {
        db.execute("""
            CREATE TABLE IF NOT EXISTS trust_apply(apply_no VARCHAR PRIMARY KEY, tenant_id BIGINT,
                enterprise_id BIGINT, business_date DATE, status VARCHAR, total_amount DECIMAL(22,2),
                reason VARCHAR, updated_at TIMESTAMP)
            """);
        db.execute("CREATE TABLE IF NOT EXISTS trust_review_link(apply_no VARCHAR,instance_id VARCHAR,task_id VARCHAR,reviewer VARCHAR)");
        db.execute("CREATE TABLE IF NOT EXISTS trust_decision(apply_no VARCHAR,action VARCHAR,opinion VARCHAR)");
        db.execute("CREATE TABLE IF NOT EXISTS trust_detail(apply_no VARCHAR,ticket_no VARCHAR,amount DECIMAL(20,2))");
        db.execute("""
            CREATE TABLE IF NOT EXISTS trust_settlement(apply_no VARCHAR,ticket_no VARCHAR,command_no VARCHAR UNIQUE,
                receipt_no VARCHAR UNIQUE,outcome VARCHAR,PRIMARY KEY(apply_no,ticket_no))
            """);
        db.update("INSERT INTO trust_apply VALUES(?,901,90101,CURRENT_DATE,'COMMAND_READY',73000,NULL,NOW())",no);
        db.update("INSERT INTO trust_decision VALUES(?,'APPROVE','test')",no);
        db.update("INSERT INTO trust_detail VALUES(?,'DEMO506',31000),(?,'DEMO507',42000)",no,no);
    }

    private Map<String,String> row(String ticket,String status) {
        var row = new HashMap<>(Map.of("ticket",ticket,"commandNo",id(),"acceptanceNo",id(),
                "amount",ticket.equals("DEMO506") ? "31000.00" : "42000.00","status",status));
        if (!status.equals("ACCEPTED")) row.put("receiptNo",id());
        return row;
    }

    private Application scan(List<Map<String,String>> rows, Function<Item,String> post) {
        new TrustController(forms).settleBatch(owner,forms.get(owner,no),id(),rows,post);
        return forms.get(owner,no);
    }

    @Test
    void firstPostingTimeoutDoesNotBlockSecondAndOnlyFirstRetries() {
        var rows = List.of(row("DEMO506","SUCCESS"),row("DEMO507","FAILED"));
        var first = scan(rows,item -> {
            if (item.ticket().equals("DEMO506")) throw new IllegalStateException("simulated timeout");
            return "RELEASED";
        });
        assertEquals("COMMAND_READY",first.status());
        assertEquals(new Summary(0,1,1,new BigDecimal("0.00"),new BigDecimal("42000.00")),first.summary());
        var calls = new ArrayList<String>();
        var last = scan(rows,item -> { calls.add(item.ticket()); return "TRANSFERRED"; });
        assertEquals(List.of("DEMO506"),calls);
        assertEquals("PARTIAL_SUCCESS",last.status());
        assertEquals(new Summary(1,1,0,new BigDecimal("31000.00"),new BigDecimal("42000.00")),last.summary());
        forms.recordPosting(owner,no,last.details().get(0));
        assertEquals(last,forms.get(owner,no));
    }

    @Test
    void waitsForLateReceiptBeforeClosingAsAllFailed() {
        var first = row("DEMO506","FAILED");
        var late = row("DEMO507","ACCEPTED");
        var rows = List.of(first,late);
        var waiting = scan(rows,item -> "RELEASED");
        assertEquals("COMMAND_READY",waiting.status());
        assertEquals(1,waiting.summary().pendingCount());
        late.put("receiptNo",id());
        late.put("status","FAILED");
        var last = scan(rows,item -> "RELEASED");
        assertEquals("FAILED",last.status());
        assertEquals("ALL_FAILED",last.reason());
        assertEquals(new Summary(0,2,0,new BigDecimal("0.00"),new BigDecimal("73000.00")),last.summary());
    }

    @Test
    void malformedBatchCannotTriggerAnyInventoryWrite() {
        var rows = List.of(row("DEMO506","SUCCESS"),row("DEMO507","FAILED"));
        rows.get(1).put("amount","42000.01");
        assertThrows(IllegalStateException.class,()->scan(rows,item -> fail("Unexpected posting")));
        assertEquals(2,forms.get(owner,no).summary().pendingCount());
    }
}

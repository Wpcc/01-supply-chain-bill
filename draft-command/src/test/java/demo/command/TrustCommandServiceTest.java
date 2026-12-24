package demo.command;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class TrustCommandServiceTest {
    @Test
    void concurrentReplayConflictAndRollback() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:cmd;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE command_batch(apply_no CHAR(36) PRIMARY KEY, tenant_id BIGINT, enterprise_id BIGINT)");
        db.execute("""
            CREATE TABLE command_record(command_no CHAR(36) PRIMARY KEY,tenant_id BIGINT,enterprise_id BIGINT,
                apply_no CHAR(36),ticket_no VARCHAR(64),amount DECIMAL(20,2),status VARCHAR(24),check_attempts INT DEFAULT 0,acceptance_no CHAR(36),
                UNIQUE(tenant_id,enterprise_id,apply_no,ticket_no))
            """);
        db.execute("CREATE TABLE command_result(command_no CHAR(36) PRIMARY KEY,receipt_no VARCHAR(64) UNIQUE,result_code VARCHAR(32))");
        var service = new TrustCommandService(db);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        String no = UUID.randomUUID().toString(), trace = UUID.randomUUID().toString();
        var amounts = Map.of("DEMO506","31000.00","DEMO507","42000.00");
        var barrier = new CyclicBarrier(2);
        Callable<List<Map<String,String>>> call = () -> {
            barrier.await(5,TimeUnit.SECONDS);
            return tx.execute(s -> service.prepare(901,90101,no,amounts,trace));
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(call);
            var second = pool.submit(call);
            var rows = first.get(10,TimeUnit.SECONDS);
            assertEquals(2,rows.size());
            assertEquals(rows,second.get(10,TimeUnit.SECONDS));
            assertNotEquals(rows.get(0).get("commandNo"),rows.get(1).get("commandNo"));
            assertEquals("READY",rows.get(0).get("status"));
        } finally { pool.shutdownNow(); }
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                service.prepare(901,90101,no,Map.of("DEMO506","31000.00"),trace)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                service.prepare(901,90101,no,Map.of("DEMO506","31000.01","DEMO507","42000.00"),trace)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                service.prepare(902,90101,no,amounts,trace)));
        assertTrue(service.list(902,90101,no,trace).isEmpty());
        db.execute("ALTER TABLE command_record ADD CHECK(ticket_no <> 'DEMO509')");
        assertThrows(org.springframework.dao.DataAccessException.class, () -> tx.execute(s ->
                service.prepare(901,90101,UUID.randomUUID().toString(),Map.of("DEMO508","1.00","DEMO509","2.00"),trace)));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM command_batch",Integer.class));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM command_record",Integer.class));
    }
}

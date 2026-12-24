package demo.command;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptServiceTest {
    private String id() { return UUID.randomUUID().toString(); }

    @Test
    void duplicateAndConflictingReceipts() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:receipt;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var db = new JdbcTemplate(source);
        db.execute("""
            CREATE TABLE command_record(command_no CHAR(36) PRIMARY KEY,apply_no CHAR(36),ticket_no VARCHAR(64),
                amount DECIMAL(20,2),status VARCHAR(24),acceptance_no CHAR(36))
            """);
        db.execute("CREATE TABLE command_result(command_no CHAR(36) PRIMARY KEY,receipt_no VARCHAR(64) UNIQUE,result_code VARCHAR(32))");
        var service = new ReceiptService(db);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        String cmd=id(), other=id(), ack=id(), receipt=id();
        for (String no : List.of(cmd,other))
            db.update("INSERT INTO command_record VALUES(?,?,'DEMO508',53000,'UNKNOWN',?)",no,id(),ack);
        assertEquals("RETRY",service.record(cmd,ack,receipt,"DEMO508","53000.00","SUCCESS",id()));
        db.update("UPDATE command_record SET status='ACCEPTED'");
        assertEquals("CONFLICT",service.record(cmd,id(),receipt,"DEMO508","53000.00","SUCCESS",id()));
        assertEquals("CONFLICT",service.record(cmd,ack,receipt,"DEMO508","53000.01","SUCCESS",id()));
        var start=new CyclicBarrier(2);
        Callable<String> call=()->{
            start.await(5,TimeUnit.SECONDS);
            return tx.execute(s -> service.record(cmd,ack,receipt,"DEMO508","53000.00","SUCCESS",id()));
        };
        var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(call);
            var b=pool.submit(call);
            assertEquals(Set.of("RECORDED","DUPLICATE"),Set.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS)));
        } finally { pool.shutdownNow(); }
        assertEquals("CONFLICT",service.record(cmd,ack,receipt,"DEMO508","53000.00","FAILED",id()));
        assertEquals("CONFLICT",service.record(cmd,ack,id(),"DEMO508","53000.00","SUCCESS",id()));
        assertEquals("CONFLICT",tx.execute(s->service.record(other,ack,receipt,"DEMO508","53000.00","SUCCESS",id())));
        assertEquals("ACCEPTED",db.queryForObject("SELECT status FROM command_record WHERE command_no=?",String.class,other));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM command_result",Integer.class));
    }
}

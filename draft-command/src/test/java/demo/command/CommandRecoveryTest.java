package demo.command;

import demo.api.Exchange;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class CommandRecoveryTest {
    @Test
    void verifyBeforeResendAndRecoverLostCallback() {
        var db=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:recovery;MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        db.execute("""
            CREATE TABLE command_record(command_no VARCHAR PRIMARY KEY,apply_no VARCHAR,ticket_no VARCHAR,
              amount DECIMAL(20,2),status VARCHAR,acceptance_no VARCHAR,check_attempts INT,next_check TIMESTAMP)
            """);
        db.execute("CREATE TABLE command_result(command_no VARCHAR PRIMARY KEY,receipt_no VARCHAR UNIQUE,result_code VARCHAR)");
        String id=UUID.randomUUID().toString(), ack=UUID.randomUUID().toString(), receipt=UUID.randomUUID().toString();
        db.update("INSERT INTO command_record VALUES(?,'app','DEMO508',53000,'UNKNOWN',NULL,0,NOW(3))",id);
        var worker=new CommandRecovery(db,new ReceiptService(db));
        class Stub implements Exchange {
            int attempts, submits;
            String state="OFFLINE";
            public Map<String,String> lookup(String command,String trace) {
                attempts++;
                if (state.equals("OFFLINE")) throw new IllegalStateException("test channel down");
                if (state.equals("NOT_FOUND")) return Map.of("status",state);
                return Map.of("status",state,"ticket","DEMO508","amount","53000.00","acceptanceNo",ack,"receiptNo",receipt);
            }
            public String respond(String command,String no,String decision,String trace) { throw new AssertionError(); }
            public String submit(String command,String ticket,String amount,String trace) {
                assertEquals(id,command);
                submits++;
                return ack;
            }
        }
        var channel=new Stub();
        ReflectionTestUtils.setField(worker,"exchange",channel);
        Runnable tick=()->{db.update("UPDATE command_record SET next_check=NOW(3)"); worker.scan();};
        for(int i=0;i<7;i++) tick.run();
        assertEquals(6,channel.attempts);
        assertEquals(0,channel.submits);
        db.update("UPDATE command_record SET check_attempts=0");
        channel.state="NOT_FOUND";
        tick.run();
        assertEquals(1,channel.submits);
        assertEquals("ACCEPTED",db.queryForObject("SELECT status FROM command_record",String.class));
        tick.run();
        assertEquals(1,channel.submits);
        assertEquals(6,db.queryForObject("SELECT check_attempts FROM command_record",Integer.class));
        db.update("UPDATE command_record SET check_attempts=0");
        channel.state="SUCCESS";
        tick.run();
        tick.run();
        assertEquals(receipt,db.queryForObject("SELECT receipt_no FROM command_result",String.class));
        assertEquals("SUCCESS",db.queryForObject("SELECT status FROM command_record",String.class));
        assertEquals(1,channel.submits);
    }
}

package demo.command;

import demo.api.DiscountBank;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class DiscountInstructionTest {
    private final JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
    private final DiscountInstructionService service=new DiscountInstructionService(db);
    private final Map<String,String> form=Map.of("bank","BANK01","amount","80000.00");
    private final String app=UUID.randomUUID().toString();
    private int sends;
    private Map<String,String> accepted;
    private boolean offline;

    @BeforeEach void schema() throws Exception {
        String sql=Files.readString(Path.of("../database/08e-bank.sql")).split(";")[1];
        db.execute(sql.replace(" ENGINE=InnoDB","").replace("ON UPDATE CURRENT_TIMESTAMP(3)",""));
        ReflectionTestUtils.setField(service,"bank",new DiscountBank() {
            public Map<String,String> accept(long t,long e,String id,String instruction,Map<String,String> input) {
                sends++;
                accepted=Map.of("instruction",instruction,"acceptance",UUID.randomUUID().toString(),
                    "fingerprint",DiscountBank.fingerprint(input),"bank",input.get("bank"));
                return sends==1?Map.of():accepted;
            }
            public Map<String,String> lookup(long t,long e,String id) {
                if(offline) throw new IllegalStateException("offline");
                return accepted;
            }
        });
    }

    void checkNow() {
        db.update("UPDATE discount_instruction SET next_check='2020-01-01'");
        service.reconcile();
    }

    @Test void recoverLostReplyWithoutResending() {
        assertEquals("UNKNOWN",service.submit(1,2,app,form).get("status"));
        assertEquals("NOT_SUBMITTED",service.status(1,3,app).get("status"));
        assertEquals("UNKNOWN",service.submit(1,2,app,form).get("status"));
        offline=true;
        checkNow();
        assertEquals("UNKNOWN",service.status(1,2,app).get("status"));
        offline=false;
        checkNow();
        assertEquals(accepted.get("acceptance"),service.submit(1,2,app,form).get("acceptance"));
        assertEquals("CONFLICT",service.submit(1,2,app,Map.of("bank","OTHER")).get("status"));
        assertEquals(1,sends);
    }

    @Test void missingOrderCanReuseOriginalInstruction() {
        String number=service.submit(1,2,app,form).get("instruction");
        accepted=Map.of();
        checkNow();
        assertEquals("READY",service.status(1,2,app).get("status"));
        assertEquals(1,sends);
        var replay=service.submit(1,2,app,form);
        assertEquals("ACCEPTED",replay.get("status"));
        assertEquals(number,replay.get("instruction"));
        assertEquals(2,sends);
    }

    @Test void unrelatedAcceptanceIsQuarantined() {
        service.submit(1,2,app,form);
        accepted=new HashMap<>(accepted);
        accepted.put("instruction",UUID.randomUUID().toString());
        checkNow();
        assertEquals("CONFLICT",service.submit(1,2,app,form).get("status"));
        assertEquals(1,sends);
    }
}
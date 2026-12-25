package demo.command;

import demo.api.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class FundingServiceTest {
    final JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
    final FundingService service=new FundingService(db);
    final String id=UUID.randomUUID().toString(), acceptance=UUID.randomUUID().toString();
    final String receipt=UUID.randomUUID().toString(), instruction=UUID.randomUUID().toString();
    final Map<String,String> reply=new HashMap<>();
    int calls;
    boolean offline;

    @BeforeEach void setup() throws Exception {
        db.execute(Files.readString(Path.of("../database/08e-bank.sql")).split(";")[1]
            .replace(" ENGINE=InnoDB","").replace("ON UPDATE CURRENT_TIMESTAMP(3)",""));
        db.execute(Files.readString(Path.of("../database/08f-funding.sql")).split(";")[3].replace(" ENGINE=InnoDB",""));
        reply.put("bank","BANK01");
        reply.put("proceeds","79520.00");
        db.update("""
            INSERT INTO discount_instruction(tenant,enterprise,application,bank,instruction,fingerprint,state,acceptance)
            VALUES(1,2,?,'BANK01',?,?,'ACCEPTED',?)
            """,id,instruction,DiscountBank.fingerprint(reply),acceptance);
        reply.put("instruction",instruction);
        reply.put("acceptance",acceptance);
        reply.put("receipt",receipt);
        reply.put("outcome","FUNDED");
        reply.put("paid","79520.00");
        ReflectionTestUtils.setField(service,"payouts",(BankPayouts)(t,e,a,b)->reply);
        ReflectionTestUtils.setField(service,"limits",Proxy.newProxyInstance(CreditLimits.class.getClassLoader(),
            new Class[]{CreditLimits.class},(proxy,method,args)->{
                assertEquals("settle",method.getName());
                assertEquals(id,args[3]);
                assertEquals(receipt,args[4]);
                calls++;
                if(offline) throw new IllegalStateException("offline");
                return (Boolean)args[5]?"USED":"RELEASED";
            }));
    }

    @Test void verifyBeforeSettlementAndRecoverAfterOutage() {
        assertFalse(service.notifyResult(acceptance,"other"));
        reply.put("paid","80000.00");
        assertFalse(service.notifyResult(acceptance,receipt));
        assertEquals("WAITING",service.status(1,2,id).get("status"));
        reply.put("paid","79520.00");
        assertTrue(service.notifyResult(acceptance,receipt));
        assertTrue(service.notifyResult(acceptance,receipt));
        assertFalse(service.notifyResult(acceptance,UUID.randomUUID().toString()));
        offline=true;
        service.settle();
        assertEquals("PENDING",service.status(1,2,id).get("creditState"));
        db.update("UPDATE discount_funding SET next_attempt='2020-01-01'");
        offline=false;
        service.settle();
        service.settle();
        assertEquals(2,calls);
        assertEquals("USED",service.status(1,2,id).get("creditState"));
        assertEquals("NOT_ACCEPTED",service.status(2,2,id).get("status"));
    }

    @Test void missingFailureNotificationReleasesOnce() {
        reply.put("outcome","FAILED");
        reply.put("paid","0.00");
        service.recover();
        service.settle();
        assertTrue(service.notifyResult(acceptance,receipt));
        service.recover();
        service.settle();
        var result=service.status(1,2,id);
        assertEquals("QUERY",result.get("source"));
        assertEquals("FAILED",result.get("status"));
        assertEquals("RELEASED",result.get("creditState"));
        assertEquals(1,calls);
    }

    @Test void wrongApplicationFingerprintCannotChangeCredit() {
        reply.put("bank","BANK02");
        service.recover();
        service.settle();
        assertEquals("WAITING",service.status(1,2,id).get("status"));
        assertEquals(0,calls);
    }
}
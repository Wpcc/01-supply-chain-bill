package demo.business;

import demo.api.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class DiscountSettlementTest {
    final UUID id=UUID.randomUUID();
    final String receipt=UUID.randomUUID().toString();
    final JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource(
        "jdbc:h2:mem:"+id+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
    final DiscountSettlementController service=new DiscountSettlementController(db);
    final Map<String,String> result=new HashMap<>();
    int calls;

    @BeforeEach void setup() throws Exception {
        db.execute("""
            CREATE TABLE discount_apply(apply_no CHAR(36) PRIMARY KEY,tenant_id BIGINT,enterprise_id BIGINT,
            bank_code VARCHAR(16),ticket_no VARCHAR(32),face_amount DECIMAL(18,2),interest DECIMAL(18,2),status VARCHAR(24))
            """);
        db.execute(Files.readString(Path.of("../database/08g-posting.sql")).split(";")[3].replace(" ENGINE=InnoDB",""));
        db.update("INSERT INTO discount_apply VALUES(?,901,90101,'BANK01','DEMO802',80000,480,'APPROVED')",id.toString());
        result.putAll(Map.of("status","FAILED","creditState","RELEASED","paid","0.00","bank","BANK01",
            "applyNo",id.toString(),"receipt",receipt));
        ReflectionTestUtils.setField(service,"funding",new FundingReceipts() {
            public boolean notifyResult(String a,String r) { throw new AssertionError(); }
            public Map<String,String> status(long t,long e,String app) { return result; }
        });
        ReflectionTestUtils.setField(service,"limits",Proxy.newProxyInstance(CreditLimits.class.getClassLoader(),
            new Class[]{CreditLimits.class},(proxy,method,args)->{
                assertEquals("settled",method.getName());
                assertEquals(receipt,args[4]);
                return true;
            }));
        ReflectionTestUtils.setField(service,"store",(DiscountPosting)(t,e,a,ticket,amount,r,outcome)->{
            assertEquals(receipt,r);
            assertEquals("FAILED",outcome);
            calls++;
            return "RELEASED";
        });
    }

    @Test void waitsForCreditAndReleasesJustOnce() {
        result.put("creditState","PENDING");
        service.recover();
        assertEquals("WAITING",service.status("trust-demo",id).state());
        result.put("creditState","RELEASED");
        service.recover();
        assertEquals("RELEASED",service.retry("trust-demo",id).state());
        assertEquals(1,calls);
    }

    @Test void conflictIsNotRetried() {
        result.put("paid","100.00");
        service.recover();
        assertEquals("CONFLICT",service.retry("trust-demo",id).state());
        assertEquals(0,calls);
    }

    @Test void retryAfterAutomaticLimit() {
        db.update("""
            INSERT INTO discount_settlement(apply_no,receipt,outcome,attempts,next_attempt)
            VALUES(?,?,'FAILED',6,'2020-01-01')
            """,id.toString(),receipt);
        service.recover();
        assertEquals(0,calls);
        assertEquals("RELEASED",service.retry("trust-demo",id).state());
        assertEquals(1,calls);
    }
}
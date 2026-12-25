package demo.store;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class DiscountPostingTest {
    private final String id=UUID.randomUUID().toString(),receipt=UUID.randomUUID().toString();
    private JdbcTemplate db;
    private DiscountPostingService store;

    @BeforeEach void setup() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+id+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"),new ClassPathResource("locks.sql")).execute(ds);
        db=new JdbcTemplate(ds);
        db.execute(Files.readString(Path.of("../database/08g-posting.sql")).split(";")[1].replace(" ENGINE=InnoDB",""));
        store=new DiscountPostingService(db,new TransactionTemplate(new DataSourceTransactionManager(ds)));
        db.update("""
            INSERT INTO bill_inventory(tenant_id,enterprise_id,ticket_no,face_amount,status,version)
            VALUES(1,2,'DEMO802',80000,'LOCKED',1)
            """);
        db.update("""
            INSERT INTO inventory_lock(tenant_id,enterprise_id,ticket_no,request_id,purpose,state)
            VALUES(1,2,'DEMO802',?,'DISCOUNT','LOCKED')
            ""","DT:"+id);
        db.update("""
            INSERT INTO inventory_flow(tenant_id,enterprise_id,ticket_no,request_id,event_type,inventory_version,trace_id)
            VALUES(1,2,'DEMO802',?,'LOCKED',1,?)
            ""","DT:"+id,id);
    }

    String post(String outcome) { return store.post(1,2,id,"DEMO802","80000.00",receipt,outcome); }

    @Test void fundedOnce() {
        assertEquals("CONFLICT",store.post(1,2,id,"DEMO802","79999.00",receipt,"FUNDED"));
        for(int i=0;i<2;i++) assertEquals("DISCOUNTED",post("FUNDED"));
        assertEquals("CONFLICT",post("FAILED"));
        assertEquals("DISCOUNTED",db.queryForObject("SELECT status FROM bill_inventory",String.class));
        assertEquals("CONSUMED",db.queryForObject("SELECT state FROM inventory_lock",String.class));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM inventory_flow",Integer.class));
    }

    @Test void failedReplayPreservesNextLock() {
        assertEquals("RELEASED",post("FAILED"));
        assertEquals("AVAILABLE",db.queryForObject("SELECT status FROM bill_inventory",String.class));
        db.update("UPDATE bill_inventory SET version=3,status='LOCKED'");
        db.update("""
            INSERT INTO inventory_lock(tenant_id,enterprise_id,ticket_no,request_id,purpose,state)
            VALUES(1,2,'DEMO802','NEXT','TRUST','LOCKED')
            """);
        assertEquals("RELEASED",post("FAILED"));
        assertEquals("CONFLICT",store.post(1,2,id,"DEMO802","80000",UUID.randomUUID().toString(),"FAILED"));
        assertEquals("LOCKED",db.queryForObject("SELECT status FROM bill_inventory",String.class));
        assertEquals(3,db.queryForObject("SELECT version FROM bill_inventory",Integer.class));
    }

    @Test void wrongVersionOrLockDoesNotMoveStock() {
        db.update("UPDATE bill_inventory SET version=2");
        assertEquals("CONFLICT",post("FUNDED"));
        db.update("UPDATE bill_inventory SET version=1");
        db.update("UPDATE inventory_lock SET state='RELEASED'");
        assertEquals("CONFLICT",post("FUNDED"));
        assertEquals("LOCKED",db.queryForObject("SELECT status FROM bill_inventory",String.class));
    }

    @Test void rollbackOnJournalError() {
        db.execute("ALTER TABLE discount_posting ADD CHECK(amount<100)");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->post("FUNDED"));
        assertEquals("LOCKED",db.queryForObject("SELECT status FROM bill_inventory",String.class));
        assertEquals("LOCKED",db.queryForObject("SELECT state FROM inventory_lock",String.class));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM inventory_flow",Integer.class));
    }
}
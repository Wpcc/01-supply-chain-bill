package demo.store;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class PostingTest {
    private String id() { return UUID.randomUUID().toString(); }

    @Test
    void retryAfterCommitCannotReleaseANewerLock() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:posting;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"),new ClassPathResource("locks.sql")).execute(source);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ReservationMapper.class);
        var mapper = new SqlSessionTemplate(sessions).getMapper(ReservationMapper.class);
        var db = new JdbcTemplate(source);
        var store = new TrustInventoryService(db,mapper,new TransactionTemplate(new DataSourceTransactionManager(source)));
        db.execute("CREATE TABLE trust_batch(apply_no CHAR(36) PRIMARY KEY,tenant_id BIGINT,enterprise_id BIGINT,tickets VARCHAR(255),amounts VARCHAR(600),result VARCHAR(64))");
        db.execute("CREATE TABLE trust_posting(apply_no CHAR(36),ticket_no VARCHAR(32),command_no CHAR(36) UNIQUE,receipt_no CHAR(36) UNIQUE,outcome VARCHAR(16),PRIMARY KEY(apply_no,ticket_no))");
        String no=id(), command=id(), receipt=id();
        db.update("INSERT INTO trust_batch VALUES(?,901,90101,'DEMO506,DEMO507','31000.00,42000.00','LOCKED')",no);
        for (String ticket : new String[]{"DEMO506","DEMO507"}) {
            db.update("INSERT INTO bill_inventory(tenant_id,enterprise_id,ticket_no,face_amount,status) VALUES(901,90101,?,?,'LOCKED')",
                    ticket,ticket.equals("DEMO506") ? 31000 : 42000);
            mapper.reserve(new ReservationMapper.Command(901,90101,ticket,"XT:"+no+":"+ticket,"TRUST",false,id()));
        }
        assertEquals("RELEASED",store.settle(901,90101,no,"DEMO507","42000.00",command,receipt,"FAILED",id()));
        assertEquals("SETTLING",db.queryForObject("SELECT result FROM trust_batch",String.class));
        db.update("UPDATE bill_inventory SET status='LOCKED',version=version+1 WHERE ticket_no='DEMO507'");
        mapper.reserve(new ReservationMapper.Command(901,90101,"DEMO507","NEXT","TRUST",false,id()));
        assertEquals("RELEASED",store.settle(901,90101,no,"DEMO507","42000.00",command,receipt,"FAILED",id()));
        assertThrows(IllegalStateException.class,()->store.settle(901,90101,no,"DEMO507","42000.00",command,receipt,"SUCCESS",id()));
        assertEquals("LOCKED",db.queryForObject("SELECT status FROM bill_inventory WHERE ticket_no='DEMO507'",String.class));
        assertThrows(org.springframework.dao.DuplicateKeyException.class,()->
                store.settle(901,90101,no,"DEMO506","31000.00",id(),receipt,"SUCCESS",id()));
        assertEquals("LOCKED",db.queryForObject("SELECT status FROM bill_inventory WHERE ticket_no='DEMO506'",String.class));
        String c=id(),r=id();
        for (int i=0;i<2;i++) assertEquals("TRANSFERRED",store.settle(901,90101,no,"DEMO506","31000.00",c,r,"SUCCESS",id()));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM inventory_flow",Integer.class));
        assertEquals("SETTLED",db.queryForObject("SELECT result FROM trust_batch",String.class));
        db.execute("CREATE TABLE trust_return_posting(command_no CHAR(36) PRIMARY KEY,return_no CHAR(36) UNIQUE,inventory_version INT)");
        String returnNo=id();
        assertEquals("RECEIVED",store.receive(901,90101,no,"DEMO506",c,returnNo,id()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT status FROM bill_inventory WHERE ticket_no='DEMO506'",String.class));
        db.update("UPDATE bill_inventory SET status='LOCKED',version=version+1 WHERE ticket_no='DEMO506'");
        assertEquals("RECEIVED",store.receive(901,90101,no,"DEMO506",c,returnNo,id()));
        assertThrows(IllegalStateException.class,()->store.receive(901,90101,no,"DEMO506",c,id(),id()));
        assertEquals("LOCKED",db.queryForObject("SELECT status FROM bill_inventory WHERE ticket_no='DEMO506'",String.class));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM inventory_flow WHERE event_type='RECEIVED'",Integer.class));
    }
}

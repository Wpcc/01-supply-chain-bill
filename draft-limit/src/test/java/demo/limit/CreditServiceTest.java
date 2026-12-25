package demo.limit;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class CreditServiceTest {
    private JdbcTemplate db;
    private CreditService service;

    @BeforeEach void schema() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        db=new JdbcTemplate(ds);
        String sql=Files.readString(Path.of("../database/08d-credit.sql"));
        for(String statement:sql.split(";")) {
            if(statement.strip().startsWith("CREATE TABLE")) db.execute(statement.replace(" ENGINE=InnoDB",""));
        }
        db.update("INSERT INTO credit_account(tenant,enterprise,bank,total,expires) VALUES(1,2,'B',100,'2099-12-31')");
        service=new CreditService(db,new TransactionTemplate(new DataSourceTransactionManager(ds)));
    }

    @Test void onlyOneCanFreeze() throws Exception {
        var ready=new CyclicBarrier(2);
        var results=new ArrayList<FutureTask<String>>();
        for(String id:List.of("first","second")) {
            var task=new FutureTask<String>(()->{ready.await(5,TimeUnit.SECONDS);return service.freeze(1,2,"B",id,"80");});
            results.add(task);
            new Thread(task).start();
        }
        assertEquals(Set.of("FROZEN","INSUFFICIENT"),Set.of(results.get(0).get(10,TimeUnit.SECONDS),
                results.get(1).get(10,TimeUnit.SECONDS)));
        assertEquals("20.00",service.balance(1,2,"B").get("available"));
        assertEquals(1,service.history(1,2,"B",1).size());
    }

    @Test void finalOutcomesCannotBeReversedOrDoubleCounted() {
        for(int i=0;i<2;i++) assertEquals("FROZEN",service.freeze(1,2,"B","first","35.55"));
        assertEquals("CONFLICT",service.freeze(1,2,"B","first","35.56"));
        for(int i=0;i<2;i++) assertEquals("USED",service.settle(1,2,"B","first","PAID",true));
        assertEquals("CONFLICT",service.settle(1,2,"B","first","PAID",false));
        assertEquals("FROZEN",service.freeze(1,2,"B","second","64.45"));
        assertEquals("CONFLICT",service.settle(1,2,"B","second","PAID",true));
        for(int i=0;i<2;i++) assertEquals("RELEASED",service.settle(1,2,"B","second","FAIL",false));
        assertEquals("RELEASED",service.freeze(1,2,"B","second","64.45"));
        assertEquals("CONFLICT",service.settle(1,2,"B","second","OTHER",true));
        assertEquals("64.45",service.balance(1,2,"B").get("available"));
        assertEquals("35.55",service.balance(1,2,"B").get("used"));
        assertEquals(4,service.history(1,2,"B",1).size());
        assertEquals("NONE",service.status(1,3,"B","first"));
    }

    @Test void staleChangesAndExpiredAccounts() {
        service.freeze(1,2,"B","first","80");
        assertEquals("BELOW_COMMITTED",service.configure(1,2,"B","C",1,"79","2099-12-31"));
        assertEquals("CONFLICT",service.configure(1,2,"B","C",0,"90","2099-12-31"));
        for(int i=0;i<2;i++) assertEquals("CONFIGURED",service.configure(1,2,"B","C",1,"90","2020-01-01"));
        assertEquals("CONFLICT",service.configure(1,2,"B","C",1,"95","2020-01-01"));
        assertEquals("EXPIRED",service.freeze(1,2,"B","next","5"));
        assertEquals("RELEASED",service.settle(1,2,"B","first","FAIL",false));
    }

    @Test void journalFailureRollsBackHoldAndAccount() {
        db.execute("ALTER TABLE credit_flow ADD CONSTRAINT reject_event CHECK(event_type<>'FROZEN')");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
            ()->service.freeze(1,2,"B","first","80"));
        assertEquals("NONE",service.status(1,2,"B","first"));
        assertEquals("100.00",service.balance(1,2,"B").get("available"));
    }
}
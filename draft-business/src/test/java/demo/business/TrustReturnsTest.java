package demo.business;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class TrustReturnsTest {
    @Test
    void competingResponsesChooseOneDecision() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:returns;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        var db=new JdbcTemplate(source);
        db.execute("""
            CREATE TABLE trust_return_order(return_no VARCHAR PRIMARY KEY,tenant_id BIGINT,enterprise_id BIGINT,
                request_id VARCHAR,apply_no VARCHAR,ticket_no VARCHAR,amount DECIMAL(20,2),command_no VARCHAR,
                status VARCHAR,opinion VARCHAR,created_at TIMESTAMP DEFAULT NOW(),updated_at TIMESTAMP DEFAULT NOW())
            """);
        String no=UUID.randomUUID().toString();
        db.update("""
            INSERT INTO trust_return_order(return_no,tenant_id,enterprise_id,ticket_no,amount,status)
            VALUES(?,901,90101,'DEMO506',31000,'PENDING')
            """,no);
        var orders=new TrustReturns(db);
        var owner=Owner.of("trust-demo");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        assertThrows(ResponseStatusException.class,()->orders.decide(Owner.of("alice"),no,true,"test"));
        var gate=new CyclicBarrier(2);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var calls=new ArrayList<Future<String>>();
            for(boolean sign : List.of(true,false)) calls.add(pool.submit(()->{
                gate.await(5,TimeUnit.SECONDS);
                try {
                    return tx.execute(s->orders.decide(owner,no,sign,"test").status());
                } catch (ResponseStatusException e) {
                    assertEquals(409,e.getStatusCode().value());
                    return "CONFLICT";
                }
            }));
            String winner=ordersAfter(calls);
            var order=orders.get(owner,no);
            assertEquals(winner,order.status());
            boolean sign=winner.equals("SIGNING");
            assertThrows(ResponseStatusException.class,()->orders.decide(owner,no,sign,"changed"));
            orders.update(order,sign ? "SIGNED" : "REJECTED");
            orders.update(order,order.status());
            assertEquals(sign ? "SIGNED" : "REJECTED",orders.decide(owner,no,sign,"test").status());
        } finally { pool.shutdownNow(); }
    }

    private String ordersAfter(List<Future<String>> calls) throws Exception {
        var outcomes=new HashSet<String>();
        for (var call:calls) outcomes.add(call.get(10,TimeUnit.SECONDS));
        assertTrue(outcomes.remove("CONFLICT"));
        assertEquals(1,outcomes.size());
        return outcomes.iterator().next();
    }
}

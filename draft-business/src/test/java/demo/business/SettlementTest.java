package demo.business;

import demo.business.TrustApplications.*;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SettlementTest {
    @Test
    void totalsUseOnlyConfirmedPostings() {
        var success = new Item("DEMO506",new BigDecimal("31000.00"),"SUCCESS","c1","r1");
        var failed = new Item("DEMO507",new BigDecimal("42000.00"),"FAILED","c2","r2");
        var pending = new Item("DEMO508",new BigDecimal("53000.00"),null,null,null);
        var mixed = Summary.of(List.of(success,failed));
        assertEquals(new Summary(1,1,0,success.amount(),failed.amount()),mixed);
        assertEquals("PARTIAL_SUCCESS",mixed.status());
        assertEquals("SUCCESS",Summary.of(List.of(success)).status());
        assertEquals("FAILED",Summary.of(List.of(failed)).status());
        var inFlight = Summary.of(List.of(failed,success,pending));
        assertEquals("COMMAND_READY",inFlight.status());
        assertEquals(1,inFlight.pendingCount());
        assertEquals(mixed.failedAmount(),inFlight.failedAmount());
        assertEquals(mixed.successAmount(),inFlight.successAmount());
    }
}

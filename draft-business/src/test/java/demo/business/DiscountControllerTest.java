package demo.business;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static demo.business.DiscountController.*;
import static org.junit.jupiter.api.Assertions.*;

class DiscountControllerTest {
    private final LocalDate date=LocalDate.of(2026,12,24);
    private final Bank bank=new Bank("BANK01","A",240,180,new BigDecimal("500000"));

    private Quote calculate(String amount,int days) {
        return price(bank,"DEMO801",new BigDecimal(amount),date,date.plusDays(days));
    }

    @Test void priceUsesActualDaysAndRoundsOnce() {
        var quote=calculate("100000.00",90);
        assertEquals(new BigDecimal("600.00"),quote.interest());
        assertEquals(new BigDecimal("99400.00"),quote.proceeds());
        assertEquals(new BigDecimal("0.01"),calculate("75",1).interest());
        confirm(quote,calculate("100000",90));
        assertThrows(ResponseStatusException.class,()->confirm(quote,calculate("100000",89)));
    }

    @Test void limitsAreInclusive() {
        calculate("500000",180);
        assertThrows(ResponseStatusException.class,()->calculate("500000.01",180));
        assertThrows(ResponseStatusException.class,()->calculate("1",181));
        assertThrows(ResponseStatusException.class,()->calculate("1",0));
        assertThrows(ResponseStatusException.class,()->calculate("0",1));
    }
}
package demo.command;

import demo.api.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class BankCommandTest {
    @Test void retryOnlyMissingFiles() {
        var command=new BankCommandService();
        class Channel implements BankChannel {
            Map<String,String> done=new HashMap<>();
            int attempts;
            public String agreement(long t,long e,String bank,boolean sign) { return "signed"; }
            public String receipt(long t,long e,String bank,String app,String kind) { return done.get(kind); }
            public String upload(long t,long e,String bank,String app,String kind,String hash,byte[] data) {
                if(++attempts==2) throw new IllegalStateException("connection lost");
                assertNull(done.put(kind,kind));
                return kind;
            }
        }
        var bank=new Channel();
        ReflectionTestUtils.setField(command,"channel",bank);
        ReflectionTestUtils.setField(command,"docs",new TradeDocuments() {
            public Map<String,String> list(long t,long e,String id) { return Map.of("state","FROZEN"); }
            public byte[] read(long t,long e,String id,String kind) { return kind.getBytes(); }
            public String put(long t,long e,String id,String k,String n,byte[] d) { throw new AssertionError(); }
            public String freeze(long t,long e,String id,String c,String i) { throw new AssertionError(); }
        });
        assertThrows(IllegalStateException.class,()->command.receipts(1,2,"bank","app",true));
        assertEquals(Set.of("CONTRACT"),command.receipts(1,2,"bank","app",false).keySet());
        for(int i=0;i<2;i++) assertEquals(2,command.receipts(1,2,"bank","app",true).size());
        assertEquals(3,bank.attempts);
    }

    @Test void rejectInvalidFiles() {
        byte[] data="%PDF-1.4 demo".getBytes();
        assertTrue(TradeContent.valid("合同.pdf",data));
        assertFalse(TradeContent.valid("invoice.png",data));
        assertFalse(TradeContent.valid("../file.pdf",data));
        assertFalse(TradeContent.valid("file.pdf",Arrays.copyOf(data,1048577)));
    }
}
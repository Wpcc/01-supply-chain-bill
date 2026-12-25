package demo.thirdparty;

import demo.api.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.jdbc.core.JdbcTemplate;

@DubboService
public class SimulatedBank implements BankChannel {
    private final JdbcTemplate db;

    public SimulatedBank(JdbcTemplate db) { this.db=db; }

    public String agreement(long t,long e,String bank,boolean sign) {
        if(sign) db.update("""
            INSERT INTO bank_agreement(tenant,enterprise,bank,agreement) VALUES(?,?,?,?)
            ON DUPLICATE KEY UPDATE agreement=agreement
            """,t,e,bank,UUID.randomUUID().toString());
        return db.query("""
            SELECT agreement FROM bank_agreement WHERE tenant=? AND enterprise=? AND bank=?
            """,(r,n)->r.getString(1),t,e,bank).stream().findFirst().orElse(null);
    }

    public String receipt(long t,long e,String bank,String id,String kind) {
        return db.query("""
            SELECT receipt FROM bank_upload WHERE tenant=? AND enterprise=? AND bank=? AND application=? AND kind=?
            """,(r,n)->r.getString(1),t,e,bank,id,kind).stream().findFirst().orElse(null);
    }

    public String upload(long t,long e,String bank,String id,String kind,String hash,byte[] data) {
        if(!Set.of("CONTRACT","INVOICE").contains(kind) || !hash.equals(TradeContent.digest(data)))
            throw new IllegalArgumentException("Invalid file");
        db.update("""
            INSERT INTO bank_upload(tenant,enterprise,bank,application,kind,digest,receipt)
            VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE receipt=receipt
            """,t,e,bank,id,kind,hash,UUID.randomUUID().toString());
        return db.queryForObject("""
            SELECT receipt FROM bank_upload WHERE tenant=? AND enterprise=? AND bank=? AND application=? AND kind=? AND digest=?
            """,String.class,t,e,bank,id,kind,hash);
    }
}
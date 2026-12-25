package demo.doc;

import demo.api.*;
import java.util.*;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DubboService
public class TradeDocumentService implements TradeDocuments {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    public TradeDocumentService(JdbcTemplate db,TransactionTemplate tx) {
        this.db=db;
        this.tx=tx;
    }

    public Map<String,String> list(long tenant,long enterprise,String application) {
        Map<String,String> result=new HashMap<>();
        result.put("state","DRAFT");
        db.query("""
            SELECT frozen,kind,filename,digest,OCTET_LENGTH(content) AS bytes
            FROM trade_folder LEFT JOIN trade_file USING(tenant,enterprise,application)
            WHERE tenant=? AND enterprise=? AND application=?
            """,r->{
                if(r.getBoolean(1)) result.put("state","FROZEN");
                String kind=r.getString(2);
                if(kind!=null) {
                    result.put(kind+"Name",r.getString(3));
                    result.put(kind+"Hash",r.getString(4));
                    result.put(kind+"Bytes",r.getString(5));
                }
            },tenant,enterprise,application);
        return result;
    }

    private boolean locked(long t,long e,String id) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT frozen FROM trade_folder WHERE tenant=? AND enterprise=? AND application=? FOR UPDATE
            """,Boolean.class,t,e,id));
    }

    public String put(long t,long e,String id,String kind,String filename,byte[] data) {
        if(!Set.of("CONTRACT","INVOICE").contains(kind) || !TradeContent.valid(filename,data)) return "INVALID";
        String hash=TradeContent.digest(data);
        return tx.execute(status->{
            db.update("""
                INSERT INTO trade_folder(tenant,enterprise,application) VALUES(?,?,?)
                ON DUPLICATE KEY UPDATE frozen=frozen
                """,t,e,id);
            boolean frozen=locked(t,e,id);
            var files=list(t,e,id);
            if(hash.equals(files.get(kind+"Hash"))) return "OK";
            if(frozen) return "FROZEN";
            db.update("""
                INSERT INTO trade_file(tenant,enterprise,application,kind,filename,digest,content)
                VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE filename=?,digest=?,content=?
                """,t,e,id,kind,filename,hash,data,filename,hash,data);
            return "OK";
        });
    }

    public byte[] read(long t,long e,String id,String kind) {
        return db.query("""
            SELECT content FROM trade_file WHERE tenant=? AND enterprise=? AND application=? AND kind=?
            """,(r,n)->r.getBytes(1),t,e,id,kind).stream().findFirst().orElse(null);
    }

    public String freeze(long t,long e,String id,String contract,String invoice) {
        if(contract==null || invoice==null || contract.equals(invoice)) return "INVALID";
        return tx.execute(status->{
            var rows=db.query("""
                SELECT frozen FROM trade_folder WHERE tenant=? AND enterprise=? AND application=? FOR UPDATE
                """,(r,n)->r.getBoolean(1),t,e,id);
            if(rows.isEmpty()) return "INCOMPLETE";
            var files=list(t,e,id);
            if(!contract.equals(files.get("CONTRACTHash")) || !invoice.equals(files.get("INVOICEHash")))
                return "CHANGED";
            if(!rows.get(0)) db.update("""
                UPDATE trade_folder SET frozen=1 WHERE tenant=? AND enterprise=? AND application=?
                """,t,e,id);
            return "OK";
        });
    }
}
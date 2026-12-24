package demo.business;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Repository
class TrustReturns {
    record Order(String returnNo,String requestId,String applyNo,String commandNo,String ticket,
                 BigDecimal amount,String status,String opinion,LocalDateTime createdAt,LocalDateTime updatedAt) {
        boolean processing() { return status.equals("SIGNING") || status.equals("REJECTING"); }
    }
    private static final RowMapper<Order> MAPPER=(r,n)->new Order(r.getString("return_no"),
            r.getString("request_id"),r.getString("apply_no"),r.getString("command_no"),r.getString("ticket_no"),
            r.getBigDecimal("amount"),r.getString("status"),r.getString("opinion"),
            r.getTimestamp("created_at").toLocalDateTime(),r.getTimestamp("updated_at").toLocalDateTime());
    private final JdbcTemplate db;
    TrustReturns(JdbcTemplate db) { this.db=db; }

    @Transactional
    public Order offer(Owner owner,String request,String apply,String ticket) {
        // An offer is bound to an original, settled ticket, not an arbitrary target or caller-supplied amount.
        var sources=db.queryForList("""
            SELECT d.amount,s.command_no FROM trust_apply a
            JOIN trust_detail d ON d.apply_no=a.apply_no
            JOIN trust_settlement s ON s.apply_no=d.apply_no AND s.ticket_no=d.ticket_no
            WHERE a.tenant_id=? AND a.enterprise_id=? AND a.apply_no=? AND d.ticket_no=?
            AND a.trustee='Demo Trustee' AND a.status IN ('SUCCESS','PARTIAL_SUCCESS') AND s.outcome='SUCCESS'
            FOR UPDATE
            """,owner.tenant(),owner.enterprise(),apply,ticket);
        if (sources.isEmpty()) throw new ResponseStatusException(CONFLICT,"NOT_RETURNABLE");
        var source=sources.get(0);
        db.update("""
            INSERT INTO trust_return_order(return_no,tenant_id,enterprise_id,request_id,apply_no,ticket_no,amount,command_no,status)
            VALUES(?,?,?,?,?,?,?,?,'PENDING') ON DUPLICATE KEY UPDATE return_no=return_no
            """,UUID.randomUUID().toString(),owner.tenant(),owner.enterprise(),request,apply,ticket,
                source.get("amount"),source.get("command_no"));
        var orders=db.query("""
            SELECT * FROM trust_return_order WHERE tenant_id=? AND enterprise_id=? AND request_id=? FOR UPDATE
            """,MAPPER,owner.tenant(),owner.enterprise(),request);
        if (orders.isEmpty() || !orders.get(0).commandNo().equals(source.get("command_no")))
            throw new ResponseStatusException(CONFLICT,"RETURN_CONFLICT");
        return orders.get(0);
    }

    Order get(Owner owner,String no) {
        var rows=db.query("SELECT * FROM trust_return_order WHERE tenant_id=? AND enterprise_id=? AND return_no=?",
                MAPPER,owner.tenant(),owner.enterprise(),no);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.get(0);
    }

    List<Order> list(Owner owner,boolean pending,int offset) {
        return db.query("""
            SELECT * FROM trust_return_order WHERE tenant_id=? AND enterprise_id=? AND (?=0 OR status='PENDING')
            ORDER BY created_at DESC,return_no DESC LIMIT 20 OFFSET ?
            """,MAPPER,owner.tenant(),owner.enterprise(),pending ? 1 : 0,offset);
    }

    @Transactional
    public Order decide(Owner owner,String no,boolean sign,String opinion) {
        String next=sign ? "SIGNING" : "REJECTING";
        db.update("""
            UPDATE trust_return_order SET status=?,opinion=?
            WHERE tenant_id=? AND enterprise_id=? AND return_no=? AND status='PENDING'
            """,next,opinion,owner.tenant(),owner.enterprise(),no);
        var order=get(owner,no);
        if (!Set.of(next,sign ? "SIGNED" : "REJECTED").contains(order.status()) || !opinion.equals(order.opinion()))
            throw new ResponseStatusException(CONFLICT,"DECISION_CONFLICT");
        return order;
    }

    List<Order> pending(Owner owner) {
        return db.query("""
            SELECT * FROM trust_return_order WHERE tenant_id=? AND enterprise_id=?
            AND status IN ('SIGNING','REJECTING') AND updated_at<NOW(3)-INTERVAL 15 SECOND
            ORDER BY updated_at LIMIT 10
            """,MAPPER,owner.tenant(),owner.enterprise());
    }

    void update(Order order,String next) {
        db.update("UPDATE trust_return_order SET status=?,updated_at=NOW(3) WHERE return_no=? AND status=?",
                next,order.returnNo(),order.status());
    }
}

package demo.business;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Repository
class TrustApplications {
    record Item(String ticket, BigDecimal amount, String outcome, String commandNo, String receiptNo) {}
    record Summary(int successCount, int failedCount, int pendingCount,
                   BigDecimal successAmount, BigDecimal failedAmount) {
        static Summary of(List<Item> details) {
            int successes=0, failures=0;
            BigDecimal paid=BigDecimal.ZERO.setScale(2), failed=BigDecimal.ZERO.setScale(2);
            for (var item : details) {
                if ("SUCCESS".equals(item.outcome())) {
                    successes++;
                    paid=paid.add(item.amount());
                } else if ("FAILED".equals(item.outcome())) {
                    failures++;
                    failed=failed.add(item.amount());
                } else if (item.outcome()!=null) throw new IllegalStateException("Invalid outcome");
            }
            return new Summary(successes,failures,details.size()-successes-failures,paid,failed);
        }

        String status() {
            if (pendingCount>0) return "COMMAND_READY";
            if (successCount==0) return "FAILED";
            return failedCount==0 ? "SUCCESS" : "PARTIAL_SUCCESS";
        }
    }
    record Form(String requestId, String trustee, LocalDate businessDate, List<String> tickets) {}
    record Application(String applyNo, String requestId, String trustee, LocalDate businessDate,
                       String status, String reason, BigDecimal totalAmount, List<Item> details,
                       String instanceId, String taskId, String reviewer, String action, String opinion, Summary summary) {
        List<String> tickets() { return details.stream().map(Item::ticket).toList(); }
    }
    record Pending(Owner owner, String no) {}

    private final JdbcTemplate db;
    TrustApplications(JdbcTemplate db) { this.db = db; }

    @Transactional
    public Application create(Owner owner, Form form) {
        String id = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO trust_apply(apply_no,tenant_id,enterprise_id,request_id,trustee,business_date,status)
            VALUES(?,?,?,?,?,?,'LOCKING') ON DUPLICATE KEY UPDATE request_id=request_id
            """,id,owner.tenant(),owner.enterprise(),form.requestId(),form.trustee(),form.businessDate());
        String no = db.queryForObject("""
            SELECT apply_no FROM trust_apply WHERE tenant_id=? AND enterprise_id=? AND request_id=? FOR UPDATE
            """,String.class,owner.tenant(),owner.enterprise(),form.requestId());
        if (id.equals(no)) {
            for (String ticket : form.tickets()) {
                db.update("INSERT INTO trust_detail(apply_no,ticket_no) VALUES(?,?)",no,ticket);
            }
        }
        return checked(get(owner,no), form);
    }

    @Transactional(readOnly=true)
    public Optional<Application> findExisting(Owner owner, Form form) {
        return db.queryForList("""
            SELECT apply_no FROM trust_apply WHERE tenant_id=? AND enterprise_id=? AND request_id=?
            """, String.class, owner.tenant(), owner.enterprise(), form.requestId())
                .stream().findFirst().map(no -> checked(get(owner,no), form));
    }

    private Application checked(Application app, Form form) {
        if (!app.tickets().equals(form.tickets()) || !app.trustee().equals(form.trustee())
                || !app.businessDate().equals(form.businessDate())) {
            throw new ResponseStatusException(CONFLICT,"KEY_CONFLICT");
        }
        return app;
    }

    @Transactional(readOnly=true)
    public Application get(Owner owner, String no) {
        var rows = db.queryForList("""
            SELECT a.*,l.instance_id,l.task_id,l.reviewer,d.action,d.opinion FROM trust_apply a
            LEFT JOIN trust_review_link l ON l.apply_no=a.apply_no
            LEFT JOIN trust_decision d ON d.apply_no=a.apply_no
            WHERE a.apply_no=? AND a.tenant_id=? AND a.enterprise_id=?
            """,no,owner.tenant(),owner.enterprise());
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var row = rows.get(0);
        var details = db.query("""
                SELECT d.ticket_no,d.amount,s.outcome,s.command_no,s.receipt_no FROM trust_detail d
                LEFT JOIN trust_settlement s ON s.apply_no=d.apply_no AND s.ticket_no=d.ticket_no
                WHERE d.apply_no=? ORDER BY d.ticket_no
                """,(rs,i) -> new Item(rs.getString(1),rs.getBigDecimal(2),rs.getString(3),
                        rs.getString(4),rs.getString(5)),no);
        return new Application(no,(String)row.get("request_id"),(String)row.get("trustee"),
                LocalDate.parse(row.get("business_date").toString()),(String)row.get("status"),
                (String)row.get("reason"),(BigDecimal)row.get("total_amount"),details,
                (String)row.get("instance_id"),(String)row.get("task_id"),(String)row.get("reviewer"),
                (String)row.get("action"),(String)row.get("opinion"),"APPROVE".equals(row.get("action")) ? Summary.of(details) : null);
    }

    @Transactional
    public Application withdraw(Owner owner, String no) {
        db.update("""
            UPDATE trust_apply SET status='RELEASING' WHERE apply_no=? AND tenant_id=? AND enterprise_id=?
            AND status='PENDING_APPROVAL'
            """,no,owner.tenant(),owner.enterprise());
        var app = get(owner,no);
        if (!Set.of("RELEASING","WITHDRAWN").contains(app.status())) throw new ResponseStatusException(CONFLICT);
        return app;
    }

    @Transactional
    public void finish(Application app, Map<String,String> reply) {
        String outcome = Objects.requireNonNull(reply.get("result"));
        if ("RELEASING".equals(app.status())) {
            if (!"RELEASED".equals(outcome)) throw new IllegalStateException("Unknown release result");
            db.update("UPDATE trust_apply SET status='WITHDRAWN' WHERE apply_no=? AND status='RELEASING'", app.applyNo());
        } else if ("LOCKED".equals(outcome)) {
            BigDecimal total = app.tickets().stream().map(t -> new BigDecimal(reply.get(t)))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            int updated = db.update("""
                UPDATE trust_apply SET status='STARTING_REVIEW',total_amount=?
                WHERE apply_no=? AND status='LOCKING'
                """,total,app.applyNo());
            if (updated == 1) {
                for (String ticket : app.tickets()) {
                    db.update("UPDATE trust_detail SET amount=? WHERE apply_no=? AND ticket_no=?",
                            new BigDecimal(reply.get(ticket)),app.applyNo(),ticket);
                }
            }
        } else if (outcome.matches("INVALID_DATE|(NOT_FOUND|OCCUPIED|INCOMPLETE|MATURED|PLEDGED):DEMO[0-9]{3}")) {
            db.update("UPDATE trust_apply SET status='FAILED',reason=? WHERE apply_no=? AND status='LOCKING'",
                    outcome,app.applyNo());
        } else throw new IllegalStateException("Unrecognized outcome");
    }

    @Transactional
    public void attach(Application app, Map<String,String> review) {
        int changed = db.update("""
            UPDATE trust_apply SET status='PENDING_APPROVAL'
            WHERE apply_no=? AND status='STARTING_REVIEW'
            """,app.applyNo());
        if (changed == 1) {
            db.update("""
                INSERT INTO trust_review_link(apply_no,instance_id,task_id,reviewer)
                VALUES(?,?,?,?)
                """,app.applyNo(),review.get("instanceId"),review.get("taskId"),review.get("reviewer"));
        }
    }

    @Transactional(readOnly=true)
    public Application byTask(Owner owner, String reviewer, String taskId) {
        var ids = db.queryForList("""
            SELECT a.apply_no FROM trust_apply a JOIN trust_review_link l ON a.apply_no=l.apply_no
            WHERE a.tenant_id=? AND a.enterprise_id=? AND l.reviewer=? AND l.task_id=?
            """,String.class,owner.tenant(),owner.enterprise(),reviewer,taskId);
        if (ids.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return get(owner,ids.get(0));
    }

    @Transactional
    public Application decide(Owner owner, String reviewer, String taskId, String action, String opinion) {
        int changed = db.update("""
            UPDATE trust_apply a JOIN trust_review_link l ON a.apply_no=l.apply_no
            SET a.status='DECIDING'
            WHERE a.tenant_id=? AND a.enterprise_id=? AND l.reviewer=? AND l.task_id=?
              AND a.status='PENDING_APPROVAL'
            """,owner.tenant(),owner.enterprise(),reviewer,taskId);
        var app = byTask(owner,reviewer,taskId);
        if (changed == 1) {
            db.update("INSERT INTO trust_decision(apply_no,action,opinion) VALUES(?,?,?)",
                    app.applyNo(),action,opinion);
            return get(owner,app.applyNo());
        }
        if (!action.equals(app.action()) || !opinion.equals(app.opinion()))
            throw new ResponseStatusException(CONFLICT,"DECISION_CONFLICT");
        return app;
    }

    void reviewed(Application app, String status) {
        db.update("UPDATE trust_apply SET status=? WHERE apply_no=? AND status='DECIDING'",
                status,app.applyNo());
    }

    void commandsReady(String no) {
        db.update("UPDATE trust_apply SET status='COMMAND_READY' WHERE apply_no=? AND status='PENDING_COMMAND'",no);
    }

    @Transactional
    public void recordPosting(Owner owner, String no, Item item) {
        String status = db.queryForObject("""
            SELECT status FROM trust_apply WHERE apply_no=? AND tenant_id=? AND enterprise_id=? FOR UPDATE
            """,String.class,no,owner.tenant(),owner.enterprise());
        var app = get(owner,no);
        var original = app.details().stream().filter(d -> d.ticket().equals(item.ticket())).findFirst().orElseThrow();
        if (item.equals(original)) return;
        if (!"COMMAND_READY".equals(status) || !"APPROVE".equals(app.action()) || original.outcome()!=null
                || !item.amount().equals(original.amount()) || !Set.of("SUCCESS","FAILED").contains(item.outcome()))
            throw new IllegalStateException("Conflicting settlement");
        db.update("""
            INSERT INTO trust_settlement(apply_no,ticket_no,command_no,receipt_no,outcome) VALUES(?,?,?,?,?)
            """,no,item.ticket(),item.commandNo(),item.receiptNo(),item.outcome());
        var summary = get(owner,no).summary();
        if (summary.pendingCount()==0) {
            if (app.totalAmount().compareTo(summary.successAmount().add(summary.failedAmount()))!=0)
                throw new IllegalStateException("Settlement total mismatch");
            db.update("UPDATE trust_apply SET status=?,reason=? WHERE apply_no=?",
                    summary.status(),summary.successCount()==0 ? "ALL_FAILED" : null,no);
        }
    }

    List<Pending> awaitingReceipts() {
        return db.query("""
            SELECT tenant_id,enterprise_id,apply_no FROM trust_apply
            WHERE status='COMMAND_READY' ORDER BY updated_at,apply_no LIMIT 10
            """,(rs,i) -> new Pending(new Owner(rs.getLong(1),rs.getLong(2)),rs.getString(3)));
    }

    List<Pending> pending() {
        return db.query("""
            SELECT tenant_id,enterprise_id,apply_no FROM trust_apply
            WHERE status IN ('LOCKING','STARTING_REVIEW','RELEASING','DECIDING','PENDING_COMMAND') AND updated_at < NOW() - INTERVAL 15 SECOND
            ORDER BY updated_at LIMIT 10
            """,(rs,i) -> new Pending(new Owner(rs.getLong(1),rs.getLong(2)),rs.getString(3)));
    }

    void defer(Application app) {
        db.update("UPDATE trust_apply SET updated_at=NOW(3) WHERE apply_no=? AND status=?",app.applyNo(),app.status());
    }
}

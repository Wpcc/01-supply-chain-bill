-- Expected demo state immediately after settlement, before DEMO507 is reused.
WITH totals AS (
    SELECT a.apply_no, a.tenant_id, a.enterprise_id, a.status, a.total_amount,
           SUM(IF(s.outcome='SUCCESS',d.amount,0)) AS success_amount,
           SUM(IF(s.outcome='FAILED',d.amount,0)) AS failed_amount,
           COUNT(*) - COUNT(s.receipt_no) AS pending
    FROM draft_business.trust_apply a
    JOIN draft_business.trust_detail d ON BINARY d.apply_no=BINARY a.apply_no
    LEFT JOIN draft_business.trust_settlement s ON BINARY s.apply_no=BINARY d.apply_no AND BINARY s.ticket_no=BINARY d.ticket_no
    WHERE a.tenant_id=901 AND a.enterprise_id=90101
    GROUP BY a.apply_no,a.tenant_id,a.enterprise_id,a.status,a.total_amount
)
SELECT t.apply_no,t.status,t.success_amount,t.failed_amount,d.ticket_no,s.outcome,
       i.status AS stock,l.state,f.event_type,f.trace_id,
       IF(t.pending=0 AND t.total_amount=t.success_amount+t.failed_amount
          AND t.status=IF(t.success_amount=0,'FAILED',IF(t.failed_amount=0,'SUCCESS','PARTIAL_SUCCESS'))
          AND c.amount=d.amount AND BINARY c.status=BINARY s.outcome AND BINARY c.command_no=BINARY s.command_no
          AND BINARY r.receipt_no=BINARY s.receipt_no AND BINARY r.result_code=BINARY s.outcome
          AND BINARY p.receipt_no=BINARY s.receipt_no AND BINARY p.command_no=BINARY s.command_no AND BINARY p.outcome=BINARY s.outcome
          AND b.result='SETTLED' AND i.status=IF(s.outcome='SUCCESS','TRANSFERRED','AVAILABLE')
          AND l.state=IF(s.outcome='SUCCESS','CONSUMED','RELEASED')
          AND f.event_type=IF(s.outcome='SUCCESS','TRANSFERRED','RELEASED')
          AND f.inventory_version=i.version
          AND (SELECT COUNT(*) FROM draft_store.inventory_flow h
               WHERE h.tenant_id=t.tenant_id AND h.enterprise_id=t.enterprise_id
                 AND BINARY h.request_id=BINARY l.request_id AND h.event_type<>'LOCKED')=1,
          'PASS','CHECK') AS verdict
FROM totals t JOIN draft_business.trust_detail d ON BINARY d.apply_no=BINARY t.apply_no
LEFT JOIN draft_business.trust_settlement s ON BINARY s.apply_no=BINARY t.apply_no AND BINARY s.ticket_no=BINARY d.ticket_no
LEFT JOIN draft_command.command_record c ON BINARY c.apply_no=BINARY t.apply_no AND BINARY c.ticket_no=BINARY d.ticket_no
    AND c.tenant_id=t.tenant_id AND c.enterprise_id=t.enterprise_id
LEFT JOIN draft_command.command_result r ON BINARY r.command_no=BINARY c.command_no
LEFT JOIN draft_store.trust_batch b ON BINARY b.apply_no=BINARY t.apply_no AND b.tenant_id=t.tenant_id AND b.enterprise_id=t.enterprise_id
LEFT JOIN draft_store.trust_posting p ON BINARY p.apply_no=BINARY b.apply_no AND BINARY p.ticket_no=BINARY d.ticket_no
LEFT JOIN draft_store.bill_inventory i ON i.tenant_id=t.tenant_id AND i.enterprise_id=t.enterprise_id
    AND BINARY i.ticket_no=BINARY d.ticket_no
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=t.tenant_id AND l.enterprise_id=t.enterprise_id
    AND BINARY l.request_id=BINARY CONCAT('XT:',t.apply_no,':',d.ticket_no)
LEFT JOIN draft_store.inventory_flow f ON f.tenant_id=t.tenant_id AND f.enterprise_id=t.enterprise_id
    AND BINARY f.request_id=BINARY l.request_id AND f.event_type<>'LOCKED'
WHERE d.ticket_no IN ('DEMO506','DEMO507','DEMO508') AND c.acceptance_no IS NOT NULL
ORDER BY d.ticket_no;

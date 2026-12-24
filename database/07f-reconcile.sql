-- Local demo only. Detect missing records on either side and never rewrite financial data.
WITH keys_to_check AS (
    SELECT BINARY command_no AS command_no FROM draft_command.command_record
    UNION SELECT BINARY command_no AS command_no FROM draft_mock.exchange_acceptance
    UNION SELECT BINARY command_no AS command_no FROM draft_business.trust_settlement
    UNION SELECT BINARY command_no AS command_no FROM draft_store.trust_posting
), totals AS (
    SELECT d.apply_no, SUM(d.amount) total, COUNT(*) tickets,
           COUNT(s.command_no) settled,SUM(s.outcome='SUCCESS') successes
    FROM draft_business.trust_detail d
    LEFT JOIN draft_business.trust_settlement s ON BINARY s.apply_no=BINARY d.apply_no AND BINARY s.ticket_no=BINARY d.ticket_no
    GROUP BY d.apply_no
)
SELECT k.command_no, BINARY COALESCE(c.apply_no,'-') apply_no, BINARY COALESCE(c.ticket_no,'-') ticket_no,
       CASE
       WHEN c.command_no IS NULL THEN 'ORPHAN'
       WHEN a.apply_no IS NULL OR d.ticket_no IS NULL OR c.amount<>d.amount OR a.total_amount<>t.total THEN 'APPLICATION_MISMATCH'
       WHEN c.status IN ('UNKNOWN','ACCEPTED') AND c.check_attempts>=6 THEN 'MANUAL_CHECK'
       WHEN o.delivered_at IS NULL AND o.attempts>=6 THEN 'MANUAL_DELIVERY'
       WHEN c.status IN ('READY','UNKNOWN') THEN 'PENDING'
       WHEN m.command_no IS NULL OR NOT (BINARY c.acceptance_no<=>BINARY m.acceptance_no) OR m.amount_fen<>c.amount*100
            OR BINARY m.ticket_no<>BINARY c.ticket_no THEN 'ACCEPTANCE_MISMATCH'
       WHEN c.status='ACCEPTED' THEN 'PENDING'
       WHEN r.command_no IS NULL OR o.command_no IS NULL OR BINARY r.receipt_no<>BINARY o.receipt_no
            OR BINARY r.result_code<>BINARY c.status OR BINARY o.outcome<>BINARY c.status THEN 'RECEIPT_MISMATCH'
       WHEN (p.command_no IS NULL OR s.command_no IS NULL) AND a.status='COMMAND_READY'
            AND r.received_at>NOW()-INTERVAL 60 SECOND THEN 'PENDING'
       WHEN p.command_no IS NULL OR s.command_no IS NULL OR BINARY p.receipt_no<>BINARY r.receipt_no OR BINARY s.receipt_no<>BINARY r.receipt_no
            OR BINARY p.apply_no<>BINARY c.apply_no OR BINARY s.apply_no<>BINARY c.apply_no OR BINARY p.ticket_no<>BINARY c.ticket_no OR BINARY s.ticket_no<>BINARY c.ticket_no
            OR BINARY p.outcome<>BINARY c.status OR BINARY s.outcome<>BINARY c.status THEN 'POSTING_MISMATCH'
       WHEN l.state IS NULL OR l.state<>IF(c.status='SUCCESS','CONSUMED','RELEASED')
            OR i.id IS NULL OR (c.status='SUCCESS' AND back.command_no IS NULL
                AND (i.status<>'TRANSFERRED' OR i.version<>f.inventory_version))
            OR (back.command_no IS NOT NULL AND (c.status<>'SUCCESS' OR back.inventory_version<>f.inventory_version+1
                OR i.version<back.inventory_version OR (i.version=back.inventory_version AND i.status<>'AVAILABLE')))
            OR (i.version=f.inventory_version AND c.status='FAILED' AND i.status<>'AVAILABLE')
            OR f.event_type IS NULL OR f.event_type<>IF(c.status='SUCCESS','TRANSFERRED','RELEASED')
            OR f.inventory_version>i.version THEN 'INVENTORY_MISMATCH'
       WHEN a.status<>CASE WHEN t.settled<t.tickets THEN 'COMMAND_READY'
                          WHEN t.successes=0 THEN 'FAILED' WHEN t.successes=t.tickets THEN 'SUCCESS'
                          ELSE 'PARTIAL_SUCCESS' END THEN 'TOTAL_MISMATCH'
       ELSE 'OK' END verdict
FROM keys_to_check k
LEFT JOIN draft_command.command_record c ON BINARY c.command_no=BINARY k.command_no
LEFT JOIN draft_command.command_result r ON BINARY r.command_no=BINARY k.command_no
LEFT JOIN draft_mock.exchange_acceptance m ON BINARY m.command_no=BINARY k.command_no
LEFT JOIN draft_mock.receipt_outbox o ON BINARY o.command_no=BINARY k.command_no
LEFT JOIN draft_business.trust_apply a ON BINARY a.apply_no=BINARY c.apply_no AND a.tenant_id=c.tenant_id AND a.enterprise_id=c.enterprise_id
LEFT JOIN draft_business.trust_detail d ON BINARY d.apply_no=BINARY c.apply_no AND BINARY d.ticket_no=BINARY c.ticket_no
LEFT JOIN totals t ON BINARY t.apply_no=BINARY c.apply_no
LEFT JOIN draft_business.trust_settlement s ON BINARY s.command_no=BINARY k.command_no
LEFT JOIN draft_store.trust_posting p ON BINARY p.command_no=BINARY k.command_no
LEFT JOIN draft_store.trust_return_posting back ON BINARY back.command_no=BINARY k.command_no
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=c.tenant_id AND l.enterprise_id=c.enterprise_id
    AND BINARY l.request_id=BINARY CONCAT('XT:',c.apply_no,':',c.ticket_no)
LEFT JOIN draft_store.inventory_flow f ON f.tenant_id=c.tenant_id AND f.enterprise_id=c.enterprise_id
    AND f.request_id=l.request_id AND f.event_type<>'LOCKED'
LEFT JOIN draft_store.bill_inventory i ON i.tenant_id=c.tenant_id AND i.enterprise_id=c.enterprise_id
    AND BINARY i.ticket_no=BINARY c.ticket_no
UNION ALL
SELECT '-',BINARY a.apply_no,BINARY d.ticket_no,'MISSING_COMMAND'
FROM draft_business.trust_apply a JOIN draft_business.trust_detail d ON BINARY d.apply_no=BINARY a.apply_no
LEFT JOIN draft_command.command_record c ON BINARY c.apply_no=BINARY a.apply_no AND BINARY c.ticket_no=BINARY d.ticket_no
WHERE (a.status IN ('COMMAND_READY','PARTIAL_SUCCESS','SUCCESS') OR a.reason='ALL_FAILED')
  AND c.command_no IS NULL
UNION ALL
SELECT BINARY x.command_no,BINARY x.apply_no,BINARY x.ticket_no,
    CASE WHEN c.status IS NULL OR c.status<>'SUCCESS' OR x.amount<>c.amount THEN 'RETURN_SOURCE_MISMATCH'
         WHEN x.status IN ('SIGNING','REJECTING') THEN 'PENDING'
         WHEN x.status='PENDING' AND y.return_no IS NULL AND z.return_no IS NULL THEN 'PENDING'
         WHEN x.status='REJECTED' AND y.decision='REJECT' AND z.return_no IS NULL THEN 'OK'
         WHEN x.status='SIGNED' AND y.decision='SIGN' AND z.return_no IS NOT NULL
              AND f.event_type='RECEIVED' AND f.inventory_version=z.inventory_version THEN 'OK'
         ELSE 'RETURN_MISMATCH' END
FROM draft_business.trust_return_order x
LEFT JOIN draft_command.command_record c ON BINARY c.command_no=BINARY x.command_no
    AND c.tenant_id=x.tenant_id AND c.enterprise_id=x.enterprise_id
    AND BINARY c.ticket_no=BINARY x.ticket_no AND BINARY c.apply_no=BINARY x.apply_no
LEFT JOIN draft_mock.return_response y ON BINARY y.return_no=BINARY x.return_no AND BINARY y.command_no=BINARY x.command_no
LEFT JOIN draft_store.trust_return_posting z ON BINARY z.return_no=BINARY x.return_no AND BINARY z.command_no=BINARY x.command_no
LEFT JOIN draft_store.inventory_flow f ON f.tenant_id=x.tenant_id AND f.enterprise_id=x.enterprise_id
    AND BINARY f.ticket_no=BINARY x.ticket_no AND BINARY f.request_id=BINARY CONCAT('RT:',x.return_no)
UNION ALL
SELECT BINARY p.command_no,'-','-','ORPHAN_RETURN'
FROM draft_store.trust_return_posting p LEFT JOIN draft_business.trust_return_order x
  ON BINARY p.return_no=BINARY x.return_no AND BINARY p.command_no=BINARY x.command_no
WHERE x.return_no IS NULL;

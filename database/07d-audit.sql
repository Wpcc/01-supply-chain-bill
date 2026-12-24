-- Read-only check after 07D. Expect one PASS per submitted demo ticket.
SELECT d.ticket_no, a.apply_no, a.status AS application_status, c.command_no,
       c.status, c.acceptance_no, o.attempts, r.receipt_no, i.status AS inventory,
       IF(a.status='COMMAND_READY' AND c.status=IF(d.ticket_no='DEMO507','FAILED','SUCCESS')
          AND m.acceptance_no=c.acceptance_no AND m.ticket_no=c.ticket_no
          AND c.amount=d.amount AND m.amount_fen=d.amount*100
          AND r.receipt_no=o.receipt_no AND r.result_code=c.status AND o.outcome=c.status AND o.delivered_at IS NOT NULL AND i.status='LOCKED' AND l.state='LOCKED',
          'PASS','CHECK') AS verdict
FROM draft_business.trust_apply a
JOIN draft_business.trust_detail d ON d.apply_no=a.apply_no
LEFT JOIN draft_command.command_record c ON c.apply_no=a.apply_no AND c.ticket_no=d.ticket_no
    AND c.tenant_id=a.tenant_id AND c.enterprise_id=a.enterprise_id
LEFT JOIN draft_mock.exchange_acceptance m ON m.command_no=c.command_no
LEFT JOIN draft_mock.receipt_outbox o ON o.command_no=c.command_no
LEFT JOIN draft_command.command_result r ON r.command_no=c.command_no
LEFT JOIN draft_store.bill_inventory i ON i.tenant_id=a.tenant_id AND i.enterprise_id=a.enterprise_id
    AND BINARY i.ticket_no=BINARY d.ticket_no
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=a.tenant_id AND l.enterprise_id=a.enterprise_id
    AND BINARY l.request_id=BINARY CONCAT('XT:',a.apply_no,':',d.ticket_no)
WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND d.ticket_no IN ('DEMO506','DEMO507','DEMO508')
ORDER BY d.ticket_no;

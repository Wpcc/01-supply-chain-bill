-- Read-only verification for the 07B demo applications before dispatch.
SELECT a.apply_no, a.status, a.total_amount, d.ticket_no, d.amount,
       c.command_no, c.status AS command_status, i.status AS inventory_status,
       IF(a.status='COMMAND_READY' AND b.apply_no IS NOT NULL
          AND c.status='READY' AND c.amount=d.amount
          AND i.status='LOCKED' AND l.state='LOCKED'
          AND r.command_no IS NULL
          AND (SELECT COUNT(*) FROM draft_command.command_record x
               WHERE x.apply_no=a.apply_no AND x.tenant_id=a.tenant_id AND x.enterprise_id=a.enterprise_id)
              = (SELECT COUNT(*) FROM draft_business.trust_detail y WHERE y.apply_no=a.apply_no)
          AND a.total_amount=(SELECT SUM(z.amount) FROM draft_business.trust_detail z WHERE z.apply_no=a.apply_no),
          'PASS','CHECK') AS verdict
FROM draft_business.trust_apply a
JOIN draft_business.trust_detail d ON d.apply_no=a.apply_no
LEFT JOIN draft_command.command_batch b ON b.apply_no=a.apply_no
    AND b.tenant_id=a.tenant_id AND b.enterprise_id=a.enterprise_id
LEFT JOIN draft_command.command_record c ON c.apply_no=b.apply_no AND c.ticket_no=d.ticket_no
    AND c.tenant_id=b.tenant_id AND c.enterprise_id=b.enterprise_id
LEFT JOIN draft_command.command_result r ON r.command_no=c.command_no
LEFT JOIN draft_store.bill_inventory i ON i.tenant_id=a.tenant_id AND i.enterprise_id=a.enterprise_id
    AND BINARY i.ticket_no=BINARY d.ticket_no
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=a.tenant_id AND l.enterprise_id=a.enterprise_id
    AND BINARY l.request_id=BINARY CONCAT('XT:',a.apply_no,':',d.ticket_no)
WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND d.ticket_no IN ('DEMO506','DEMO507','DEMO508')
ORDER BY d.ticket_no;

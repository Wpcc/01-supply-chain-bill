-- Read-only demo verification immediately after check-return.ps1.
SELECT x.return_no,x.ticket_no,x.amount,x.status,m.decision,
       i.status AS inventory,i.version,p.inventory_version AS received_version,
       (SELECT COUNT(*) FROM draft_store.inventory_flow f
        WHERE f.tenant_id=x.tenant_id AND f.enterprise_id=x.enterprise_id
          AND BINARY f.request_id=BINARY CONCAT('RT:',x.return_no)
          AND f.event_type='RECEIVED') AS received_events,
       a.status AS original_status
FROM draft_business.trust_return_order x
JOIN draft_business.trust_apply a ON a.apply_no=x.apply_no
LEFT JOIN draft_mock.return_response m ON BINARY m.return_no=BINARY x.return_no
    AND BINARY m.command_no=BINARY x.command_no
LEFT JOIN draft_store.trust_return_posting p ON BINARY p.return_no=BINARY x.return_no
    AND BINARY p.command_no=BINARY x.command_no
LEFT JOIN draft_store.bill_inventory i ON i.tenant_id=x.tenant_id AND i.enterprise_id=x.enterprise_id
    AND BINARY i.ticket_no=BINARY x.ticket_no
WHERE x.tenant_id=901 AND x.enterprise_id=90101
ORDER BY x.created_at DESC LIMIT 20;

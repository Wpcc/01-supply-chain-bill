SELECT a.ticket_no,a.apply_no,a.status,a.task_id,a.decision,p.END_ACT_ID_,p.DELETE_REASON_,
       l.state AS reservation,
       (SELECT COUNT(*) FROM draft_store.inventory_flow f
          WHERE f.tenant_id=a.tenant_id AND f.enterprise_id=a.enterprise_id
            AND BINARY f.request_id=BINARY CONCAT('DT:',a.apply_no) AND f.event_type='RELEASED') releases
FROM draft_business.discount_apply a
LEFT JOIN draft_workflow.ACT_HI_PROCINST p ON BINARY p.PROC_INST_ID_=BINARY a.instance_id
 AND BINARY p.BUSINESS_KEY_=BINARY CONCAT('DISCOUNT:',a.tenant_id,':',a.enterprise_id,':',a.apply_no)
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=a.tenant_id AND l.enterprise_id=a.enterprise_id
 AND BINARY l.request_id=BINARY CONCAT('DT:',a.apply_no)
WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND a.instance_id IS NOT NULL
ORDER BY a.updated_at DESC LIMIT 20;
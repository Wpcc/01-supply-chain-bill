-- Read-only comparison across three local schemas for the trust-demo fixtures.
SELECT a.apply_no, a.status, l.instance_id, l.task_id, l.reviewer,
       h.BUSINESS_KEY_, h.END_TIME_, h.DELETE_REASON_,
       (SELECT COUNT(*) FROM draft_workflow.ACT_RU_TASK t
         WHERE t.PROC_INST_ID_ = h.PROC_INST_ID_) AS active_tasks,
       (SELECT COUNT(*) FROM draft_store.inventory_lock s
         WHERE s.tenant_id=a.tenant_id AND s.enterprise_id=a.enterprise_id
           AND BINARY s.request_id LIKE BINARY CONCAT('XT:',a.apply_no,':%') AND s.state='LOCKED') AS held_tickets
FROM draft_business.trust_apply a
JOIN draft_business.trust_review_link l ON l.apply_no=a.apply_no
LEFT JOIN draft_workflow.ACT_HI_PROCINST h ON BINARY h.PROC_INST_ID_ = BINARY l.instance_id
WHERE a.tenant_id=901 AND a.enterprise_id=90101
ORDER BY a.created_at DESC LIMIT 10;
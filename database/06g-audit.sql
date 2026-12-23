-- Set @run to the 12-character id from check-recovery.ps1, or use the latest run.
SET @run = COALESCE(@run, (
    SELECT SUBSTRING(request_id,3,12) FROM draft_business.trust_apply
    WHERE tenant_id=901 AND enterprise_id=90101 AND request_id LIKE 'G-%'
    ORDER BY created_at DESC LIMIT 1
));

-- Expect five distinct cases, one row per case. Each ticket must have exactly one lock and release.
WITH cases AS (
    SELECT a.request_id,a.apply_no,a.status,l.instance_id,l.task_id,d.action
    FROM draft_business.trust_apply a
    LEFT JOIN draft_business.trust_review_link l ON l.apply_no=a.apply_no
    LEFT JOIN draft_business.trust_decision d ON d.apply_no=a.apply_no
    WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND a.request_id LIKE CONCAT('G-',@run,'-%')
), tickets AS (
    SELECT c.apply_no,t.ticket_no,
           COUNT(f.request_id) AS events,
           SUM(f.event_type='LOCKED') AS locks,
           SUM(f.event_type='RELEASED') AS releases,
           MAX(IF(f.event_type='RELEASED',f.trace_id,NULL)) AS release_trace
    FROM cases c JOIN draft_business.trust_detail t ON c.apply_no=t.apply_no
    LEFT JOIN draft_store.inventory_flow f ON f.tenant_id=901 AND f.enterprise_id=90101
      AND BINARY f.request_id=BINARY CONCAT('XT:',c.apply_no,':',t.ticket_no)
    GROUP BY c.apply_no,t.ticket_no
), flows AS (
    SELECT apply_no,COUNT(*) AS tickets,
           SUM(events=2 AND locks=1 AND releases=1) AS balanced,
           MAX(release_trace) AS release_trace
    FROM tickets GROUP BY apply_no
)
SELECT c.request_id,c.apply_no,c.status,c.action,h.END_ACT_ID_,h.DELETE_REASON_,
       f.balanced,f.release_trace,
       IF(f.tickets=2 AND f.balanced=2 AND h.END_TIME_ IS NOT NULL
          AND BINARY h.PROC_INST_ID_=BINARY c.instance_id
          AND (SELECT COUNT(*) FROM draft_workflow.ACT_HI_TASKINST t
               WHERE t.PROC_INST_ID_=h.PROC_INST_ID_ AND t.END_TIME_ IS NOT NULL)=1
          AND NOT EXISTS (SELECT 1 FROM draft_workflow.ACT_RU_TASK r WHERE r.PROC_INST_ID_=h.PROC_INST_ID_)
          AND ((c.status='WITHDRAWN' AND c.action IS NULL AND h.DELETE_REASON_='TRUST_WITHDRAWN')
            OR (c.status='REJECTED' AND c.action='REJECT' AND h.END_ACT_ID_='rejected')
            OR (c.status='RETURNED' AND c.action='RETURN' AND h.END_ACT_ID_='returned')),
          'PASS','CHECK') AS verdict
FROM cases c
LEFT JOIN flows f ON f.apply_no=c.apply_no
LEFT JOIN draft_workflow.ACT_HI_PROCINST h ON BINARY h.BUSINESS_KEY_=BINARY CONCAT('TRUST:901:90101:',c.apply_no)
ORDER BY c.request_id;

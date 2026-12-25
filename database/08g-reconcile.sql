-- Demo scope. Include orphan postings and payout records so missing joins do not hide them.
WITH keys_to_check AS (
 SELECT BINARY application AS id FROM draft_command.discount_instruction
 WHERE tenant=901 AND enterprise=90101 AND state='ACCEPTED'
 UNION SELECT BINARY application FROM draft_thirdparty.discount_intake WHERE tenant=901 AND enterprise=90101
 UNION SELECT BINARY application FROM draft_store.discount_posting WHERE tenant=901 AND enterprise=90101
 UNION SELECT BINARY application FROM draft_limit.credit_hold WHERE tenant=901 AND enterprise=90101 AND state IN ('USED','RELEASED')
 UNION SELECT BINARY s.apply_no FROM draft_business.discount_settlement s
 JOIN draft_business.discount_apply a USING(apply_no) WHERE a.tenant_id=901 AND a.enterprise_id=90101
)
SELECT CAST(k.id AS CHAR) AS apply_no,a.ticket_no,p.outcome,p.paid,h.state AS credit,s.state AS settlement,
 l.state AS lock_state,x.status AS inventory,x.version,s.attempts,
 CASE
 WHEN a.apply_no IS NULL OR a.status<>'APPROVED' OR i.instruction IS NULL OR b.acceptance IS NULL THEN 'MISSING_ORDER'
 WHEN NOT (BINARY b.instruction=BINARY i.instruction AND BINARY b.bank=BINARY a.bank_code
  AND BINARY b.bank=BINARY i.bank AND BINARY b.ticket=BINARY a.ticket_no
  AND BINARY b.fingerprint=BINARY i.fingerprint AND b.face_amount=a.face_amount AND b.interest=a.interest
  AND b.proceeds=a.face_amount-a.interest AND i.state='ACCEPTED') THEN 'ORDER_MISMATCH'
 WHEN h.application IS NULL OR h.amount<>a.face_amount OR j.amount IS NULL OR j.amount<>h.amount THEN 'CREDIT_FLOW'
 WHEN l.request_id IS NULL OR l.purpose<>'DISCOUNT' OR x.id IS NULL OR orig.id IS NULL OR x.face_amount<>a.face_amount THEN 'INVENTORY_MISSING'
 WHEN s.state='CONFLICT' OR f.credit_state='CONFLICT' THEN 'CONFLICT'
 WHEN p.receipt IS NULL AND f.receipt IS NULL AND s.state IS NULL AND d.receipt IS NULL
  AND h.state='FROZEN' AND l.state='LOCKED' AND x.status='LOCKED' AND x.version=orig.inventory_version THEN 'PENDING'
 WHEN p.receipt IS NULL THEN 'BANK_RESULT_MISSING'
 WHEN f.receipt IS NULL OR f.credit_state='PENDING' THEN
  IF(s.state IS NULL AND d.receipt IS NULL AND l.state='LOCKED' AND x.status='LOCKED','PENDING','EARLY_POSTING')
 WHEN NOT (BINARY p.receipt=BINARY f.receipt AND BINARY f.acceptance=BINARY b.acceptance
  AND BINARY f.outcome=BINARY p.outcome AND p.paid=f.paid AND BINARY f.credit_state=BINARY h.state
  AND ((p.outcome='FUNDED' AND p.paid=b.proceeds AND h.state='USED')
    OR (p.outcome='FAILED' AND p.paid=0 AND h.state='RELEASED')))
  OR h.bank_ref IS NULL OR BINARY h.bank_ref<>BINARY p.receipt THEN 'FUNDING_MISMATCH'
 WHEN s.state='PENDING' AND s.attempts>=6 AND s.next_attempt<=NOW(3) THEN 'RETRY_EXHAUSTED'
 WHEN s.state IS NULL OR s.state='PENDING' THEN
  IF(TIMESTAMPDIFF(SECOND,f.settled_at,NOW(3))>180,'POSTING_OVERDUE','PENDING')
 WHEN d.receipt IS NULL OR z.id IS NULL OR s.posted_at IS NULL OR BINARY d.receipt<>BINARY p.receipt
  OR BINARY s.receipt<>BINARY p.receipt OR BINARY s.outcome<>BINARY p.outcome
  OR BINARY s.state<>BINARY d.event_type OR BINARY d.ticket<>BINARY a.ticket_no
  OR d.amount<>a.face_amount OR d.inventory_version<>orig.inventory_version+1
  OR z.inventory_version<>d.inventory_version OR BINARY z.trace_id<>BINARY p.receipt THEN 'POSTING_MISMATCH'
 WHEN p.outcome='FUNDED' AND s.state='DISCOUNTED' AND l.state='CONSUMED'
  AND x.status='DISCOUNTED' AND x.version=d.inventory_version THEN 'OK'
 WHEN p.outcome='FAILED' AND s.state='RELEASED' AND l.state='RELEASED'
  AND ((x.version=d.inventory_version AND x.status='AVAILABLE') OR x.version>d.inventory_version) THEN 'OK'
 ELSE 'INVENTORY_MISMATCH' END AS audit
FROM keys_to_check k
LEFT JOIN draft_business.discount_apply a ON BINARY a.apply_no=k.id AND a.tenant_id=901 AND a.enterprise_id=90101
LEFT JOIN draft_business.discount_settlement s ON s.apply_no=a.apply_no
LEFT JOIN draft_command.discount_instruction i ON i.tenant=a.tenant_id AND i.enterprise=a.enterprise_id
 AND BINARY i.application=BINARY a.apply_no
LEFT JOIN draft_thirdparty.discount_intake b ON b.tenant=a.tenant_id AND b.enterprise=a.enterprise_id
 AND BINARY b.application=BINARY a.apply_no AND BINARY b.acceptance=BINARY i.acceptance
LEFT JOIN draft_thirdparty.bank_payout p ON p.acceptance=b.acceptance
LEFT JOIN draft_command.discount_funding f ON f.instruction=i.instruction
LEFT JOIN draft_limit.credit_hold h ON h.tenant=a.tenant_id AND h.enterprise=a.enterprise_id
 AND BINARY h.bank=BINARY a.bank_code AND BINARY h.application=BINARY a.apply_no
LEFT JOIN draft_limit.credit_flow j ON j.tenant=h.tenant AND j.enterprise=h.enterprise AND j.bank=h.bank
 AND j.reference_no=h.application AND j.event_type=h.state
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=a.tenant_id AND l.enterprise_id=a.enterprise_id
 AND BINARY l.ticket_no=BINARY a.ticket_no AND BINARY l.request_id=BINARY CONCAT('DT:',a.apply_no)

LEFT JOIN draft_store.discount_posting d ON d.tenant=a.tenant_id AND d.enterprise=a.enterprise_id
 AND BINARY d.application=k.id
LEFT JOIN draft_store.bill_inventory x ON x.tenant_id=l.tenant_id AND x.enterprise_id=l.enterprise_id AND x.ticket_no=l.ticket_no
LEFT JOIN draft_store.inventory_flow orig ON orig.tenant_id=l.tenant_id AND orig.enterprise_id=l.enterprise_id
 AND orig.ticket_no=l.ticket_no AND orig.request_id=l.request_id AND orig.event_type='LOCKED'
LEFT JOIN draft_store.inventory_flow z ON z.tenant_id=l.tenant_id AND z.enterprise_id=l.enterprise_id
 AND z.ticket_no=l.ticket_no AND z.request_id=l.request_id AND BINARY z.event_type=BINARY d.event_type
ORDER BY a.apply_no;
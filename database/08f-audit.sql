-- Run after the result has been issued. No payout or incomplete credit posting is pending.
SELECT a.ticket_no,a.apply_no,p.receipt,p.outcome,p.paid,p.delivery,f.source,f.credit_state,
 h.state AS credit,h.amount,l.state AS ticket_lock,
 CASE WHEN p.receipt IS NULL OR f.receipt IS NULL OR f.credit_state='PENDING' THEN 'PENDING'
 WHEN BINARY p.receipt=BINARY f.receipt AND BINARY p.receipt=BINARY h.bank_ref
 AND BINARY f.acceptance=BINARY b.acceptance AND BINARY f.outcome=BINARY p.outcome
 AND BINARY b.instruction=BINARY i.instruction AND BINARY b.bank=BINARY a.bank_code
 AND BINARY b.fingerprint=BINARY i.fingerprint AND b.face_amount=a.face_amount AND h.amount=a.face_amount
 AND p.paid=f.paid AND l.state='LOCKED' AND l.purpose='DISCOUNT' AND j.amount=h.amount
 AND BINARY f.credit_state=BINARY h.state AND i.state='ACCEPTED'
 AND ((p.outcome='FUNDED' AND p.paid=a.face_amount-a.interest AND h.state='USED')
 OR (p.outcome='FAILED' AND p.paid=0 AND h.state='RELEASED')) THEN 'OK' ELSE 'CHECK' END AS audit
FROM draft_business.discount_apply a
JOIN draft_command.discount_instruction i ON i.tenant=a.tenant_id AND i.enterprise=a.enterprise_id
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
WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND i.state='ACCEPTED';
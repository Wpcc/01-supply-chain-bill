-- 08E acceptance snapshot, before settlement.
SELECT a.ticket_no,a.apply_no,c.state,c.attempts,c.checks,b.acceptance,
 b.face_amount,b.interest,b.proceeds,l.state AS ticket_lock,h.state AS credit_hold,
 CASE WHEN a.status='APPROVED' AND c.state='ACCEPTED'
 AND BINARY c.instruction=BINARY b.instruction AND BINARY c.acceptance=BINARY b.acceptance
 AND BINARY c.fingerprint=BINARY b.fingerprint AND BINARY a.bank_code=BINARY b.bank
 AND BINARY c.bank=BINARY b.bank AND BINARY b.ticket=BINARY a.ticket_no
 AND a.face_amount=b.face_amount AND a.interest=b.interest AND a.face_amount-a.interest=b.proceeds
 AND a.annual_bps=b.annual_bps AND a.value_date=b.value_date AND a.maturity=b.maturity
 AND h.state='FROZEN' AND h.amount=a.face_amount AND l.state='LOCKED' AND l.purpose='DISCOUNT'
 AND g.agreement=b.agreement AND u.receipt=b.contract_ref AND v.receipt=b.invoice_ref
 THEN 'OK' ELSE 'CHECK' END AS audit
FROM draft_business.discount_apply a
LEFT JOIN draft_command.discount_instruction c ON c.tenant=a.tenant_id AND c.enterprise=a.enterprise_id
 AND BINARY c.application=BINARY a.apply_no
LEFT JOIN draft_thirdparty.discount_intake b ON b.tenant=a.tenant_id AND b.enterprise=a.enterprise_id
 AND BINARY b.application=BINARY a.apply_no
LEFT JOIN draft_thirdparty.bank_agreement g ON g.tenant=b.tenant AND g.enterprise=b.enterprise AND g.bank=b.bank
LEFT JOIN draft_thirdparty.bank_upload u ON u.tenant=b.tenant AND u.enterprise=b.enterprise AND u.bank=b.bank
 AND u.application=b.application AND u.kind='CONTRACT'
LEFT JOIN draft_thirdparty.bank_upload v ON v.tenant=b.tenant AND v.enterprise=b.enterprise AND v.bank=b.bank
 AND v.application=b.application AND v.kind='INVOICE'
LEFT JOIN draft_limit.credit_hold h ON h.tenant=a.tenant_id AND h.enterprise=a.enterprise_id
 AND BINARY h.application=BINARY a.apply_no AND BINARY h.bank=BINARY a.bank_code
LEFT JOIN draft_store.inventory_lock l ON l.tenant_id=a.tenant_id AND l.enterprise_id=a.enterprise_id
 AND BINARY l.ticket_no=BINARY a.ticket_no AND BINARY l.request_id=BINARY CONCAT('DT:',a.apply_no)
WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND a.ticket_no='DEMO802' AND a.status='APPROVED';
-- Compare current balances against outstanding reservations and the latest journal snapshot.
SELECT a.bank,a.total,a.total-a.frozen-a.utilized AS available,a.frozen,a.utilized,a.expires,a.revision,
 CASE WHEN a.frozen=COALESCE(h.frozen,0) AND a.utilized=COALESCE(h.utilized,0)
 AND a.total=f.total AND a.frozen=f.frozen AND a.utilized=f.utilized AND a.expires=f.expires
 AND a.revision+1=(SELECT COUNT(*) FROM draft_limit.credit_flow x WHERE x.tenant=a.tenant
 AND x.enterprise=a.enterprise AND x.bank=a.bank) THEN 'OK' ELSE 'CHECK' END AS audit
FROM draft_limit.credit_account a
LEFT JOIN (
 SELECT tenant,enterprise,bank,SUM(IF(state='FROZEN',amount,0)) frozen,SUM(IF(state='USED',amount,0)) utilized
 FROM draft_limit.credit_hold GROUP BY tenant,enterprise,bank
) h USING(tenant,enterprise,bank)
LEFT JOIN draft_limit.credit_flow f ON f.tenant=a.tenant AND f.enterprise=a.enterprise
 AND f.bank=a.bank AND f.revision=a.revision
WHERE a.tenant=901 AND a.enterprise=90101;
SELECT h.application,h.state,h.amount,b.ticket_no,b.status,
 IF(b.face_amount=h.amount AND BINARY b.bank_code=BINARY h.bank AND j.amount=h.amount,'OK','CHECK') AS audit
FROM draft_limit.credit_hold h
LEFT JOIN draft_business.discount_apply b ON b.tenant_id=h.tenant AND b.enterprise_id=h.enterprise
 AND BINARY b.apply_no=BINARY h.application
LEFT JOIN draft_limit.credit_flow j ON j.tenant=h.tenant AND j.enterprise=h.enterprise AND j.bank=h.bank
 AND j.event_type=h.state AND j.reference_no=h.application
WHERE h.tenant=901 AND h.enterprise=90101;
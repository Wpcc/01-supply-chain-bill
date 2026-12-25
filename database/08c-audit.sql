SELECT a.apply_no,a.status,a.bank_code,g.agreement IS NOT NULL AS signed_flag,
       d.frozen,COUNT(DISTINCT f.kind) AS files,COUNT(DISTINCT u.receipt) AS matched_receipts
FROM draft_business.discount_apply a
LEFT JOIN draft_thirdparty.bank_agreement g ON g.tenant=a.tenant_id AND g.enterprise=a.enterprise_id
 AND BINARY g.bank=BINARY a.bank_code
LEFT JOIN draft_doc.trade_folder d ON d.tenant=a.tenant_id AND d.enterprise=a.enterprise_id
 AND BINARY d.application=BINARY a.apply_no
LEFT JOIN draft_doc.trade_file f ON f.tenant=d.tenant AND f.enterprise=d.enterprise AND f.application=d.application
LEFT JOIN draft_thirdparty.bank_upload u ON u.tenant=g.tenant AND u.enterprise=g.enterprise AND u.bank=g.bank
 AND BINARY u.application=BINARY a.apply_no AND BINARY u.kind=BINARY f.kind AND BINARY u.digest=BINARY f.digest
WHERE a.tenant_id=901 AND a.enterprise_id=90101 AND a.status='APPROVED'
GROUP BY a.apply_no,a.status,a.bank_code,g.agreement,d.frozen;
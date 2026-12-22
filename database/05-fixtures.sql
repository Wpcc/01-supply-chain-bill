USE draft_store;
START TRANSACTION;
INSERT INTO bill_inventory(tenant_id, enterprise_id, ticket_no, face_amount, status)
VALUES (901,90101,'DEMO501',120000.00,'AVAILABLE'),
       (901,90101,'DEMO502',80000.50,'AVAILABLE'),
       (901,90101,'DEMO503',60000.00,'AVAILABLE'),
       (901,90101,'DEMO504',10000.00,'AVAILABLE'),
       (901,90101,'DEMO505',20000.00,'AVAILABLE');
INSERT INTO inventory_terms(inventory_id,maturity,pledged)
SELECT id, IF(ticket_no='DEMO504','2020-01-01','2099-12-31'), ticket_no='DEMO505'
FROM bill_inventory WHERE tenant_id=901 AND enterprise_id=90101
AND ticket_no IN ('DEMO501','DEMO502','DEMO503','DEMO504','DEMO505');
COMMIT;

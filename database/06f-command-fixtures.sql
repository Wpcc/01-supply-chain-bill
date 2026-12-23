-- Optional, one-time fixtures for an approved two-ticket application.
USE draft_store;
START TRANSACTION;
INSERT INTO bill_inventory(tenant_id, enterprise_id, ticket_no, face_amount, status)
VALUES (901,90101,'DEMO506',31000.00,'AVAILABLE'),
       (901,90101,'DEMO507',42000.00,'AVAILABLE');
INSERT INTO inventory_terms(inventory_id,maturity,pledged)
SELECT id,'2099-12-31',0 FROM bill_inventory
WHERE tenant_id=901 AND enterprise_id=90101 AND ticket_no IN ('DEMO506','DEMO507');
COMMIT;

-- Optional one-time fixture for approval with draft-command online.
USE draft_store;
START TRANSACTION;
INSERT INTO bill_inventory(tenant_id,enterprise_id,ticket_no,face_amount,status)
VALUES (901,90101,'DEMO508',53000.00,'AVAILABLE');
INSERT INTO inventory_terms(inventory_id,maturity,pledged)
SELECT id,'2099-12-31',0 FROM bill_inventory
WHERE tenant_id=901 AND enterprise_id=90101 AND ticket_no='DEMO508';
COMMIT;

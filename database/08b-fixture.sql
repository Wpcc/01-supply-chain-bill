USE draft_store;
START TRANSACTION;
INSERT INTO bill_inventory(tenant_id,enterprise_id,ticket_no,face_amount,status)
VALUES (901,90101,'DEMO802',80000,'AVAILABLE')
ON DUPLICATE KEY UPDATE ticket_no=bill_inventory.ticket_no;
INSERT INTO inventory_terms(inventory_id,maturity,pledged)
SELECT id,DATE_ADD(CURDATE(),INTERVAL 90 DAY),FALSE FROM bill_inventory
WHERE tenant_id=901 AND enterprise_id=90101 AND ticket_no='DEMO802'
ON DUPLICATE KEY UPDATE maturity=inventory_terms.maturity;
COMMIT;
INSERT INTO bill_inventory (tenant_id, enterprise_id, ticket_no, face_amount, status)
VALUES (1, 101, 'DEMO001', 120000.00, 'AVAILABLE'),
       (1, 101, 'DEMO002',  40000.00, 'LOCKED'),
       (2, 101, 'DEMO001',  85000.00, 'LOCKED'),
       (2, 101, 'DEMO003',  35000.00, 'AVAILABLE'),
       (1, 102, 'DEMO004',  60000.00, 'AVAILABLE');
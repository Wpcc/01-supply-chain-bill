USE draft_business;
CREATE TABLE IF NOT EXISTS discount_offer (
 tenant_id BIGINT NOT NULL, enterprise_id BIGINT NOT NULL, bank_code VARCHAR(16) NOT NULL,
 bank_name VARCHAR(64) NOT NULL, annual_bps INT NOT NULL, max_days INT NOT NULL,
 ceiling DECIMAL(18,2) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 PRIMARY KEY(tenant_id,enterprise_id,bank_code),
 CHECK (annual_bps BETWEEN 1 AND 10000 AND max_days BETWEEN 1 AND 365 AND ceiling>0)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS discount_apply (
 apply_no CHAR(36) PRIMARY KEY, tenant_id BIGINT NOT NULL, enterprise_id BIGINT NOT NULL,
 request_id VARCHAR(48) NOT NULL, bank_code VARCHAR(16) NOT NULL, ticket_no VARCHAR(32) NOT NULL,
 face_amount DECIMAL(18,2) NOT NULL, annual_bps INT NOT NULL, value_date DATE NOT NULL,
 maturity DATE NOT NULL, interest DECIMAL(18,2) NOT NULL, status VARCHAR(24) NOT NULL,
 updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 UNIQUE (tenant_id,enterprise_id,request_id), INDEX(status,updated_at)
) ENGINE=InnoDB;
INSERT INTO discount_offer(tenant_id,enterprise_id,bank_code,bank_name,annual_bps,max_days,ceiling)
VALUES (901,90101,'BANK01','模拟一行',240,180,500000),(901,90101,'BANK02','模拟二行',265,365,1000000)
ON DUPLICATE KEY UPDATE bank_code=discount_offer.bank_code;
USE draft_store;
START TRANSACTION;
INSERT INTO bill_inventory(tenant_id,enterprise_id,ticket_no,face_amount,status)
VALUES (901,90101,'DEMO801',100000,'AVAILABLE')
ON DUPLICATE KEY UPDATE ticket_no=bill_inventory.ticket_no;
INSERT INTO inventory_terms(inventory_id,maturity,pledged)
SELECT id,DATE_ADD(CURDATE(),INTERVAL 90 DAY),FALSE FROM bill_inventory
WHERE tenant_id=901 AND enterprise_id=90101 AND ticket_no='DEMO801'
ON DUPLICATE KEY UPDATE maturity=inventory_terms.maturity;
COMMIT;
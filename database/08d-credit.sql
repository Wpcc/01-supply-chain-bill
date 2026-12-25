CREATE DATABASE IF NOT EXISTS draft_limit CHARACTER SET utf8mb4;
USE draft_limit;
CREATE TABLE IF NOT EXISTS credit_account (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, bank VARCHAR(16) NOT NULL,
 total DECIMAL(18,2) NOT NULL, frozen DECIMAL(18,2) NOT NULL DEFAULT 0,
 utilized DECIMAL(18,2) NOT NULL DEFAULT 0, expires DATE NOT NULL,
 revision BIGINT NOT NULL DEFAULT 0,
 PRIMARY KEY(tenant,enterprise,bank),
 CHECK(frozen>=0 AND utilized>=0 AND total>=frozen+utilized)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS credit_hold (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, bank VARCHAR(16) NOT NULL,
 application CHAR(36) NOT NULL, amount DECIMAL(18,2) NOT NULL,
 state VARCHAR(16) NOT NULL, bank_ref VARCHAR(64),
 PRIMARY KEY(tenant,enterprise,application),
 UNIQUE(tenant,enterprise,bank,bank_ref),
 FOREIGN KEY(tenant,enterprise,bank) REFERENCES credit_account(tenant,enterprise,bank),
 CHECK(amount>0 AND state IN ('FROZEN','RELEASED','USED'))
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS credit_flow (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, bank VARCHAR(16) NOT NULL,
 revision BIGINT NOT NULL, event_type VARCHAR(16) NOT NULL, reference_no VARCHAR(64) NOT NULL,
 amount DECIMAL(18,2) NOT NULL, total DECIMAL(18,2) NOT NULL, frozen DECIMAL(18,2) NOT NULL,
 utilized DECIMAL(18,2) NOT NULL, expires DATE NOT NULL, created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,bank,revision),
 UNIQUE(tenant,enterprise,bank,event_type,reference_no),
 FOREIGN KEY(tenant,enterprise,bank) REFERENCES credit_account(tenant,enterprise,bank)
) ENGINE=InnoDB;
START TRANSACTION;
INSERT INTO credit_account(tenant,enterprise,bank,total,expires)
VALUES(901,90101,'BANK01',100000,DATE_ADD(CURDATE(),INTERVAL 180 DAY)),
      (901,90101,'BANK02',50000,DATE_ADD(CURDATE(),INTERVAL 180 DAY))
ON DUPLICATE KEY UPDATE revision=revision;
INSERT INTO credit_flow(tenant,enterprise,bank,revision,event_type,reference_no,amount,total,frozen,utilized,expires)
SELECT tenant,enterprise,bank,revision,'OPEN','INIT',total,total,frozen,utilized,expires FROM credit_account
WHERE tenant=901 AND enterprise=90101 AND bank IN ('BANK01','BANK02') AND revision=0
ON DUPLICATE KEY UPDATE event_type='OPEN';
COMMIT;
USE draft_store;
CREATE TABLE IF NOT EXISTS discount_posting (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, application CHAR(36) NOT NULL,
 ticket VARCHAR(32) NOT NULL, amount DECIMAL(18,2) NOT NULL, receipt CHAR(36) NOT NULL UNIQUE,
 event_type VARCHAR(16) NOT NULL, inventory_version INT NOT NULL,
 posted_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,application),
 UNIQUE(tenant,enterprise,ticket,inventory_version),
 CHECK(event_type IN ('DISCOUNTED','RELEASED') AND amount>0)
) ENGINE=InnoDB;
USE draft_business;
CREATE TABLE IF NOT EXISTS discount_settlement (
 apply_no CHAR(36) PRIMARY KEY, receipt CHAR(36) NOT NULL UNIQUE, outcome VARCHAR(12) NOT NULL,
 state VARCHAR(16) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0,
 next_attempt DATETIME(3) NOT NULL, last_error VARCHAR(64), posted_at DATETIME(3),
 INDEX(state,next_attempt),
 FOREIGN KEY(apply_no) REFERENCES discount_apply(apply_no),
 CHECK(outcome IN ('FUNDED','FAILED')),
 CHECK(state IN ('PENDING','DISCOUNTED','RELEASED','CONFLICT'))
) ENGINE=InnoDB;
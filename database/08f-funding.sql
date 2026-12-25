USE draft_thirdparty;
CREATE TABLE IF NOT EXISTS bank_payout (
 acceptance CHAR(36) PRIMARY KEY, receipt CHAR(36) NOT NULL UNIQUE,
 outcome VARCHAR(12) NOT NULL, paid DECIMAL(18,2) NOT NULL,
 issued_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 delivery VARCHAR(12) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0,
 next_attempt DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 INDEX(delivery,next_attempt),
 FOREIGN KEY(acceptance) REFERENCES discount_intake(acceptance),
 CHECK((outcome='FUNDED' AND paid>0) OR (outcome='FAILED' AND paid=0)),
 CHECK(delivery IN ('PENDING','DELIVERED','DROPPED'))
) ENGINE=InnoDB;
USE draft_command;
CREATE TABLE IF NOT EXISTS discount_funding (
 instruction CHAR(36) PRIMARY KEY, acceptance CHAR(36) NOT NULL UNIQUE,
 receipt CHAR(36) NOT NULL UNIQUE, outcome VARCHAR(12) NOT NULL, paid DECIMAL(18,2) NOT NULL,
 source VARCHAR(12) NOT NULL, credit_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 received_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), settled_at DATETIME(3),
 next_attempt DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 attempts INT NOT NULL DEFAULT 0, INDEX(credit_state,next_attempt),
 FOREIGN KEY(instruction) REFERENCES discount_instruction(instruction),
 CHECK((outcome='FUNDED' AND paid>0) OR (outcome='FAILED' AND paid=0)),
 CHECK(credit_state IN ('PENDING','USED','RELEASED','CONFLICT'))
) ENGINE=InnoDB;
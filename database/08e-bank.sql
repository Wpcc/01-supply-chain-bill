USE draft_command;
CREATE TABLE IF NOT EXISTS discount_instruction (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, application CHAR(36) NOT NULL,
 bank VARCHAR(16) NOT NULL, instruction CHAR(36) NOT NULL UNIQUE, fingerprint CHAR(64) NOT NULL,
 state VARCHAR(16) NOT NULL, acceptance CHAR(36) UNIQUE,
 attempts INT NOT NULL DEFAULT 0, checks INT NOT NULL DEFAULT 0, next_check DATETIME(3),
 created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
 updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,application), INDEX(state,next_check),
 CHECK(state IN ('READY','UNKNOWN','ACCEPTED','CONFLICT'))
) ENGINE=InnoDB;
USE draft_thirdparty;
CREATE TABLE IF NOT EXISTS discount_intake (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, application CHAR(36) NOT NULL,
 bank VARCHAR(16) NOT NULL, instruction CHAR(36) NOT NULL UNIQUE, fingerprint CHAR(64) NOT NULL,
 acceptance CHAR(36) NOT NULL UNIQUE, ticket VARCHAR(32) NOT NULL,
 face_amount DECIMAL(18,2) NOT NULL, interest DECIMAL(18,2) NOT NULL, proceeds DECIMAL(18,2) NOT NULL,
 annual_bps INT NOT NULL, value_date DATE NOT NULL, maturity DATE NOT NULL,
 agreement CHAR(36) NOT NULL, contract_ref CHAR(36) NOT NULL, invoice_ref CHAR(36) NOT NULL,
 accepted_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,application),
 FOREIGN KEY(tenant,enterprise,bank) REFERENCES bank_agreement(tenant,enterprise,bank),
 CHECK(face_amount>0 AND interest>=0 AND proceeds>0 AND face_amount=interest+proceeds)
) ENGINE=InnoDB;
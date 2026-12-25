CREATE DATABASE IF NOT EXISTS draft_doc CHARACTER SET utf8mb4;
CREATE DATABASE IF NOT EXISTS draft_thirdparty CHARACTER SET utf8mb4;
CREATE TABLE IF NOT EXISTS draft_doc.trade_folder (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, application CHAR(36) NOT NULL,
 frozen BOOLEAN NOT NULL DEFAULT FALSE,
 PRIMARY KEY(tenant,enterprise,application)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS draft_doc.trade_file (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, application CHAR(36) NOT NULL,
 kind ENUM('CONTRACT','INVOICE') NOT NULL, filename VARCHAR(120) NOT NULL,
 digest CHAR(64) NOT NULL, content MEDIUMBLOB NOT NULL,
 updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,application,kind),
 FOREIGN KEY(tenant,enterprise,application) REFERENCES draft_doc.trade_folder(tenant,enterprise,application)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS draft_thirdparty.bank_agreement (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, bank VARCHAR(16) NOT NULL,
 agreement CHAR(36) NOT NULL UNIQUE, signed_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,bank)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS draft_thirdparty.bank_upload (
 tenant BIGINT NOT NULL, enterprise BIGINT NOT NULL, bank VARCHAR(16) NOT NULL,
 application CHAR(36) NOT NULL, kind ENUM('CONTRACT','INVOICE') NOT NULL,
 digest CHAR(64) NOT NULL, receipt CHAR(36) NOT NULL UNIQUE,
 received_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(tenant,enterprise,bank,application,kind),
 FOREIGN KEY(tenant,enterprise,bank) REFERENCES draft_thirdparty.bank_agreement(tenant,enterprise,bank)
) ENGINE=InnoDB;
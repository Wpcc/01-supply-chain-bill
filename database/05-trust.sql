CREATE DATABASE IF NOT EXISTS draft_business CHARACTER SET utf8mb4;
USE draft_business;

CREATE TABLE IF NOT EXISTS trust_apply (
    apply_no CHAR(36) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    request_id VARCHAR(48) NOT NULL,
    trustee VARCHAR(80) NOT NULL,
    business_date DATE NOT NULL,
    status VARCHAR(24) NOT NULL,
    reason VARCHAR(64),
    total_amount DECIMAL(22,2),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_request (tenant_id,enterprise_id,request_id),
    INDEX idx_pending (status,updated_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS trust_detail (
    apply_no CHAR(36) NOT NULL,
    ticket_no VARCHAR(32) NOT NULL,
    amount DECIMAL(20,2),
    PRIMARY KEY (apply_no,ticket_no),
    FOREIGN KEY (apply_no) REFERENCES trust_apply(apply_no)
) ENGINE=InnoDB;

USE draft_store;
CREATE TABLE IF NOT EXISTS inventory_terms (
    inventory_id BIGINT PRIMARY KEY,
    maturity DATE NOT NULL,
    pledged BOOLEAN NOT NULL,
    FOREIGN KEY (inventory_id) REFERENCES bill_inventory(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS trust_batch (
    apply_no CHAR(36) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    tickets VARCHAR(255) NOT NULL,
    business_date DATE NOT NULL,
    result VARCHAR(64) NOT NULL,
    amounts VARCHAR(600),
    created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB;

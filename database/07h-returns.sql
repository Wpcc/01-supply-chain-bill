USE draft_business;
CREATE TABLE IF NOT EXISTS trust_return_order (
    return_no CHAR(36) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    request_id VARCHAR(48) NOT NULL,
    apply_no CHAR(36) NOT NULL,
    ticket_no VARCHAR(32) NOT NULL,
    amount DECIMAL(20,2) NOT NULL,
    command_no CHAR(36) NOT NULL,
    status VARCHAR(16) NOT NULL,
    opinion VARCHAR(500),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    active_command CHAR(36) GENERATED ALWAYS AS (IF(status='REJECTED',NULL,command_no)) STORED,
    UNIQUE KEY uk_active(active_command),
    UNIQUE KEY uk_request(tenant_id,enterprise_id,request_id),
    KEY ix_pending(status,updated_at),
    FOREIGN KEY (apply_no,ticket_no) REFERENCES trust_settlement(apply_no,ticket_no)
) ENGINE=InnoDB;

USE draft_mock;
CREATE TABLE IF NOT EXISTS return_response (
    return_no CHAR(36) PRIMARY KEY,
    command_no CHAR(36) NOT NULL,
    decision VARCHAR(8) NOT NULL,
    signed_command CHAR(36) GENERATED ALWAYS AS (IF(decision='SIGN',command_no,NULL)) STORED,
    UNIQUE KEY uk_signed(signed_command),
    responded_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (command_no) REFERENCES receipt_outbox(command_no)
) ENGINE=InnoDB;

USE draft_store;
CREATE TABLE IF NOT EXISTS trust_return_posting (
    command_no CHAR(36) PRIMARY KEY,
    return_no CHAR(36) NOT NULL UNIQUE,
    inventory_version INT NOT NULL,
    posted_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (command_no) REFERENCES trust_posting(command_no)
) ENGINE=InnoDB;

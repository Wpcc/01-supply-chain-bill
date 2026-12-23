CREATE DATABASE IF NOT EXISTS draft_command DEFAULT CHARACTER SET utf8mb4;
USE draft_command;

CREATE TABLE IF NOT EXISTS command_record (
    command_no CHAR(36) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    apply_no CHAR(36) NOT NULL,
    ticket_no VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_apply_ticket (tenant_id,enterprise_id,apply_no,ticket_no),
    KEY ix_dispatch (status,updated_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS command_result (
    command_no CHAR(36) PRIMARY KEY,
    receipt_no VARCHAR(64) NOT NULL UNIQUE,
    result_code VARCHAR(32) NOT NULL,
    received_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (command_no) REFERENCES command_record(command_no)
) ENGINE=InnoDB;

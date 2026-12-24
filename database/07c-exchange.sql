CREATE DATABASE IF NOT EXISTS draft_mock CHARACTER SET utf8mb4;
CREATE TABLE IF NOT EXISTS draft_mock.exchange_acceptance (
    command_no CHAR(36) PRIMARY KEY,
    acceptance_no CHAR(36) NOT NULL UNIQUE,
    ticket_no VARCHAR(32) NOT NULL,
    amount_fen DECIMAL(20,0) NOT NULL,
    accepted_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB;

USE draft_command;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema='draft_command' AND table_name='command_record' AND column_name='acceptance_no'),
    'SELECT 1', 'ALTER TABLE command_record ADD COLUMN acceptance_no CHAR(36) NULL UNIQUE');
PREPARE add_acceptance FROM @ddl;
EXECUTE add_acceptance;
DEALLOCATE PREPARE add_acceptance;

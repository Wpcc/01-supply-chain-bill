-- Run after 07a, before starting the upgraded services. 07A had no command writer.
USE draft_command;
CREATE TABLE IF NOT EXISTS command_batch (
    apply_no CHAR(36) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema='draft_command' AND table_name='command_record' AND column_name='amount'),
    'SELECT 1', 'ALTER TABLE command_record ADD COLUMN amount DECIMAL(20,2) NOT NULL AFTER ticket_no');
PREPARE add_amount FROM @ddl;
EXECUTE add_amount;
DEALLOCATE PREPARE add_amount;

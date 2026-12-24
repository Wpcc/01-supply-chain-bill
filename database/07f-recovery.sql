USE draft_command;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema='draft_command' AND table_name='command_record' AND column_name='check_attempts'),
    'SELECT 1', 'ALTER TABLE command_record ADD COLUMN check_attempts INT NOT NULL DEFAULT 0,
     ADD COLUMN next_check DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
     ADD INDEX ix_check(status,next_check)');
PREPARE add_recovery FROM @ddl;
EXECUTE add_recovery;
DEALLOCATE PREPARE add_recovery;

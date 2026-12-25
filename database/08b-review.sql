USE draft_business;
-- Run after 08A with the business service stopped.
SET @migration=IF(EXISTS(SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='discount_apply' AND column_name='instance_id'),
 'SELECT 1',
 'ALTER TABLE discount_apply ADD instance_id VARCHAR(64) UNIQUE,
 ADD task_id VARCHAR(64) UNIQUE, ADD reviewer VARCHAR(64),
 ADD decision VARCHAR(16), ADD opinion VARCHAR(500),
 ADD decided_at DATETIME(3), ADD INDEX ix_discount_inbox(tenant_id,enterprise_id,reviewer,status,updated_at)');
PREPARE upgrade_discount FROM @migration;
EXECUTE upgrade_discount;
DEALLOCATE PREPARE upgrade_discount;
UPDATE discount_apply SET status='STARTING' WHERE status='PENDING_REVIEW' AND instance_id IS NULL;
-- Set @reviewed_command to one verified demo command UUID in this session before running.
-- This only re-arms the workers. No receipt, inventory, amount or business status is edited.
START TRANSACTION;
UPDATE draft_command.command_record
SET check_attempts=0,next_check=NOW(3)
WHERE tenant_id=901 AND enterprise_id=90101 AND command_no=@reviewed_command
  AND status IN ('UNKNOWN','ACCEPTED') AND check_attempts>=6;
SELECT ROW_COUNT() AS checks_rearmed;
UPDATE draft_mock.receipt_outbox o
JOIN draft_command.command_record c ON c.command_no=o.command_no
SET o.attempts=0,o.next_attempt=NOW(3)
WHERE c.tenant_id=901 AND c.enterprise_id=90101 AND c.command_no=@reviewed_command
  AND o.delivered_at IS NULL AND o.attempts>=6;
SELECT ROW_COUNT() AS deliveries_rearmed;
COMMIT;
SET @reviewed_command=NULL;

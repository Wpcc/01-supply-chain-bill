USE draft_mock;
CREATE TABLE IF NOT EXISTS receipt_outbox (
    command_no CHAR(36) PRIMARY KEY,
    receipt_no CHAR(36) NOT NULL UNIQUE,
    outcome VARCHAR(16) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    delivered_at DATETIME(3),
    FOREIGN KEY (command_no) REFERENCES exchange_acceptance(command_no),
    INDEX ix_due (delivered_at,next_attempt)
) ENGINE=InnoDB;

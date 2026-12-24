USE draft_store;
CREATE TABLE IF NOT EXISTS trust_posting (
    apply_no CHAR(36) NOT NULL,
    ticket_no VARCHAR(32) NOT NULL,
    command_no CHAR(36) NOT NULL UNIQUE,
    receipt_no VARCHAR(64) NOT NULL UNIQUE,
    outcome VARCHAR(16) NOT NULL,
    posted_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY(apply_no,ticket_no),
    FOREIGN KEY (apply_no) REFERENCES trust_batch(apply_no)
) ENGINE=InnoDB;

USE draft_business;
CREATE TABLE IF NOT EXISTS trust_settlement (
    apply_no CHAR(36) NOT NULL,
    ticket_no VARCHAR(32) NOT NULL,
    command_no CHAR(36) NOT NULL UNIQUE,
    receipt_no VARCHAR(64) NOT NULL UNIQUE,
    outcome VARCHAR(16) NOT NULL,
    settled_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY(apply_no,ticket_no),
    FOREIGN KEY (apply_no,ticket_no) REFERENCES trust_detail(apply_no,ticket_no)
) ENGINE=InnoDB;

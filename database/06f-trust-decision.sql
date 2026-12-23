CREATE TABLE IF NOT EXISTS draft_business.trust_decision (
    apply_no CHAR(36) PRIMARY KEY,
    action VARCHAR(12) NOT NULL,
    opinion VARCHAR(500) NOT NULL,
    decided_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (apply_no) REFERENCES trust_review_link(apply_no)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS draft_business.trust_review_link (
    apply_no CHAR(36) PRIMARY KEY,
    instance_id VARCHAR(64) NOT NULL UNIQUE,
    task_id VARCHAR(64) NOT NULL UNIQUE,
    reviewer VARCHAR(128) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    FOREIGN KEY (apply_no) REFERENCES trust_apply(apply_no)
) ENGINE=InnoDB;
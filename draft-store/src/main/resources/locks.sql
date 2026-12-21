CREATE TABLE IF NOT EXISTS inventory_lock (
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    ticket_no VARCHAR(32) NOT NULL,
    purpose VARCHAR(16) NOT NULL,
    state VARCHAR(16) NOT NULL,
    created_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),
    released_at TIMESTAMP(3) NULL,
    PRIMARY KEY (tenant_id, enterprise_id, request_id),
    INDEX idx_ticket (tenant_id, enterprise_id, ticket_no, state)
);

CREATE TABLE IF NOT EXISTS inventory_flow (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    enterprise_id BIGINT NOT NULL,
    ticket_no VARCHAR(32) NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    event_type VARCHAR(16) NOT NULL,
    inventory_version INT NOT NULL,
    trace_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_event (tenant_id, enterprise_id, request_id, event_type),
    UNIQUE KEY uk_change (tenant_id, enterprise_id, ticket_no, inventory_version)
);
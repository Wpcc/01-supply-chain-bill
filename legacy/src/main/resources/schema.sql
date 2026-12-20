CREATE TABLE IF NOT EXISTS inventory (
 tenant varchar(32) NOT NULL, ticket varchar(32) NOT NULL, amount decimal(18,2) NOT NULL,
 status varchar(20) NOT NULL, held_by varchar(36), PRIMARY KEY(tenant,ticket)
);
CREATE TABLE IF NOT EXISTS orders_trust (
 tenant varchar(32) NOT NULL, ref varchar(36) NOT NULL, status varchar(20) NOT NULL,
 created_at timestamp(6) DEFAULT CURRENT_TIMESTAMP(6), PRIMARY KEY(tenant,ref)
);
CREATE TABLE IF NOT EXISTS details (
 tenant varchar(32) NOT NULL, ref varchar(36) NOT NULL, ticket varchar(32) NOT NULL,
 outcome varchar(16) NOT NULL, PRIMARY KEY(tenant,ref,ticket),
 FOREIGN KEY(tenant,ref) REFERENCES orders_trust(tenant,ref),
 FOREIGN KEY(tenant,ticket) REFERENCES inventory(tenant,ticket)
);
CREATE TABLE IF NOT EXISTS journal (
 seq bigint AUTO_INCREMENT PRIMARY KEY, tenant varchar(32) NOT NULL, actor varchar(64) NOT NULL,
 ref varchar(36) NOT NULL, ticket varchar(32), action_code varchar(32) NOT NULL,
 rid varchar(36) NOT NULL, created_at timestamp(6) DEFAULT CURRENT_TIMESTAMP(6),
 INDEX journal_lookup(tenant,seq)
);
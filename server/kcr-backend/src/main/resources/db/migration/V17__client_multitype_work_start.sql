CREATE TABLE client_client_types (
    client_id   BIGINT      NOT NULL,
    client_type VARCHAR(32) NOT NULL,
    PRIMARY KEY (client_id, client_type),
    CONSTRAINT fk_client_client_types_clients
        FOREIGN KEY (client_id) REFERENCES clients (id) ON DELETE CASCADE,
    CONSTRAINT client_client_types_client_type_check
        CHECK (client_type IN ('VIP', 'TECH_PARTNER', 'WORKS_VIA_MP', 'NEWCOMER'))
);

INSERT INTO client_client_types (client_id, client_type)
SELECT id, client_type FROM clients WHERE client_type IS NOT NULL;

ALTER TABLE clients DROP COLUMN client_type;

ALTER TABLE clients ADD COLUMN work_start_date DATE;

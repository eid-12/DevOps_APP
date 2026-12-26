-- Backups of what a service stores. The files are on the host beside the services' own folders; this is their list.
-- A new table only: an older image keeps working against this schema.
CREATE TABLE service_backups (
    id              VARCHAR(36) PRIMARY KEY,
    service_id      VARCHAR(36) NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    kind            VARCHAR(16) NOT NULL,
    status          VARCHAR(16) NOT NULL,
    size_bytes      BIGINT,
    message         VARCHAR(500),
    created_at      TIMESTAMPTZ NOT NULL,
    finished_at     TIMESTAMPTZ,
    restored_at     TIMESTAMPTZ
);
CREATE INDEX idx_service_backups_service ON service_backups (service_id, created_at DESC);

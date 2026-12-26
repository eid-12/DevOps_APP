-- A preview is a service built from another branch of the repository of the service it belongs to.
-- When that one is deleted, the preview stays as an ordinary service, so nothing keeps running unseen.
-- A new nullable column only: an older image keeps working against this schema.
ALTER TABLE services ADD COLUMN preview_of VARCHAR(36) REFERENCES services(id) ON DELETE SET NULL;
CREATE INDEX idx_services_preview_of ON services (preview_of) WHERE preview_of IS NOT NULL;

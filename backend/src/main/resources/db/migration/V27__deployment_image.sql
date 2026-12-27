-- The image a deployment of a Docker service ran. Going back to an earlier deployment needs it: the service's own
-- settings may name another image or tag by then. Earlier rows take it from the compose file they were deployed with.
-- A new nullable column only: an older image keeps working against this schema.
ALTER TABLE deployments ADD COLUMN image VARCHAR(400);
UPDATE deployments d
SET image = left(substring(d.compose_snapshot FROM '\n\s+image:\s*[''"]?([^''"\s]+)'), 400)
FROM services s
WHERE s.id = d.service_id AND s.source_type = 'DOCKER' AND d.compose_snapshot IS NOT NULL;

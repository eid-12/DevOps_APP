-- Optional two-step sign-in with an authenticator app (TOTP, RFC 6238).
-- totp_secret is encrypted at rest (enc:v1:, see TokenCipher); it is set while enrolling and becomes active only
-- once totp_enabled is true. totp_last_step is the last accepted 30-second step, so a code is never accepted twice.
-- totp_recovery_codes holds SHA-256 hashes of the unused one-time recovery codes, comma separated.
-- Columns only: an older image keeps working against this schema.
ALTER TABLE users ADD COLUMN totp_secret VARCHAR(512);
ALTER TABLE users ADD COLUMN totp_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN totp_last_step BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN totp_recovery_codes TEXT;

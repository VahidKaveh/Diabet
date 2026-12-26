-- R13: store canonical request fingerprint alongside processed mutation keys
-- Nullable for install-over compatibility with existing mutation rows.
ALTER TABLE processed_mutations ADD COLUMN request_fingerprint TEXT;

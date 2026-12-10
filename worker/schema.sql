-- D1 schema for the licence backend.
--
-- One table per Firestore collection the functions used, because the data has real
-- queries (list by status, look up by device id) and SQL is the honest fit. Timestamps
-- are epoch milliseconds so nothing depends on the database's clock or time zone.

CREATE TABLE IF NOT EXISTS licenses (
    token_hash      TEXT PRIMARY KEY,
    token           TEXT NOT NULL,
    label           TEXT NOT NULL,
    device_bound    INTEGER NOT NULL,
    device_id       TEXT NOT NULL,
    status          TEXT NOT NULL,
    issued_at_ms    INTEGER NOT NULL,
    expires_at_ms   INTEGER NOT NULL,
    request_id      TEXT,
    revoked_at_ms   INTEGER,
    created_at_ms   INTEGER NOT NULL,
    updated_at_ms   INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_licenses_status ON licenses (status);
CREATE INDEX IF NOT EXISTS idx_licenses_device ON licenses (device_id);
CREATE INDEX IF NOT EXISTS idx_licenses_created ON licenses (created_at_ms);

-- The idempotency record: one row per requestId, answered with the token already
-- signed. This is what makes a retried issue a retry instead of a second licence.
CREATE TABLE IF NOT EXISTS license_requests (
    request_id      TEXT PRIMARY KEY,
    token           TEXT NOT NULL,
    token_hash      TEXT NOT NULL,
    issued_at_ms    INTEGER NOT NULL,
    expires_at_ms   INTEGER NOT NULL,
    device_bound    INTEGER NOT NULL,
    created_at_ms   INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS admin_sessions (
    session_hash    TEXT PRIMARY KEY,
    created_at_ms   INTEGER NOT NULL,
    expires_at_ms   INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS admin_auth_throttle (
    source_key      TEXT PRIMARY KEY,
    failures        INTEGER NOT NULL,
    first_at_ms     INTEGER NOT NULL,
    last_at_ms      INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS api_rate_limits (
    bucket_key      TEXT PRIMARY KEY,
    window_start_ms INTEGER NOT NULL,
    counter         INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS audit_log (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    action          TEXT NOT NULL,
    session_hash    TEXT,
    source_key      TEXT,
    license_hash    TEXT,
    detail          TEXT,
    created_at_ms   INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audit_created ON audit_log (created_at_ms);

CREATE TABLE IF NOT EXISTS replay_nonces (
    nonce           TEXT PRIMARY KEY,
    expires_at_ms   INTEGER NOT NULL
);

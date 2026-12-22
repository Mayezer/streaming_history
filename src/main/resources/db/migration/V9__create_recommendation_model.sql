CREATE TABLE recommendation_model (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    artifact BYTEA NOT NULL CHECK (octet_length(artifact) BETWEEN 1 AND 10000000),
    sha256 TEXT NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    activated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

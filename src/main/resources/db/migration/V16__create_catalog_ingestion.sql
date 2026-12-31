CREATE TABLE catalog_ingestion_run (
    id UUID PRIMARY KEY,
    scope TEXT NOT NULL CHECK (scope = 'ALL' OR scope ~ '^Q[1-9][0-9]{0,14}$'),
    query_version TEXT NOT NULL CHECK (query_version = 'wikidata-direct-film-v1'),
    policy_version TEXT NOT NULL CHECK (policy_version = 'country-year-1985-v2'),
    state TEXT NOT NULL CHECK (state IN ('PARTIAL', 'COMPLETE', 'LIMITED', 'FAILED')),
    next_offset INTEGER NOT NULL DEFAULT 0 CHECK (next_offset BETWEEN 0 AND 10000),
    pages INTEGER NOT NULL DEFAULT 0 CHECK (pages >= 0),
    received INTEGER NOT NULL DEFAULT 0 CHECK (received >= 0),
    started_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    retry_at TIMESTAMPTZ,
    lease_until TIMESTAMPTZ
);
CREATE INDEX catalog_ingestion_scope ON catalog_ingestion_run(scope, started_at DESC);

CREATE TABLE catalog_ingestion_item (
    run_id UUID NOT NULL REFERENCES catalog_ingestion_run(id) ON DELETE CASCADE,
    external_id TEXT NOT NULL CHECK (external_id ~ '^Q[1-9][0-9]{0,14}$'),
    outcome TEXT NOT NULL CHECK (outcome IN ('READY', 'PENDING_IDENTITY', 'PENDING_COUNTRY', 'PENDING_YEAR', 'BLOCKED_COUNTRY', 'BLOCKED_YEAR')),
    added BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (run_id, external_id)
);

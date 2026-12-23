CREATE TABLE recommendation_interest (
    id UUID NOT NULL UNIQUE,
    strategy TEXT NOT NULL CHECK (strategy = 'content-v1' OR strategy ~ '^ridge-v1-[0-9a-f]{16}$'),
    provider TEXT NOT NULL DEFAULT 'WIKIDATA' CHECK (provider = 'WIKIDATA'),
    external_id TEXT NOT NULL,
    score DOUBLE PRECISION NOT NULL CHECK (score > '-Infinity'::double precision AND score < 'Infinity'::double precision),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (strategy, external_id),
    FOREIGN KEY (provider, external_id) REFERENCES catalog_metadata(provider, external_id)
);

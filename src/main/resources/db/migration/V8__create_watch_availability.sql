CREATE TABLE watch_availability (
    catalog_provider TEXT NOT NULL DEFAULT 'WIKIDATA' CHECK (catalog_provider = 'WIKIDATA'),
    external_id TEXT NOT NULL,
    country TEXT NOT NULL CHECK (country = 'BR'),
    source TEXT NOT NULL CHECK (source = 'MOVIE_OF_THE_NIGHT'),
    document JSONB,
    fetched_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    attempted_at TIMESTAMPTZ NOT NULL,
    error_code TEXT CHECK (error_code = 'SOURCE_UNAVAILABLE'),
    PRIMARY KEY (external_id, country, source),
    FOREIGN KEY (catalog_provider, external_id) REFERENCES catalog_metadata(provider, external_id),
    CHECK ((document IS NULL AND fetched_at IS NULL AND expires_at IS NULL)
        OR (document IS NOT NULL AND jsonb_typeof(document) = 'object'
            AND fetched_at IS NOT NULL AND expires_at IS NOT NULL AND expires_at > fetched_at))
);

CREATE TABLE candidate_pool (
    provider TEXT NOT NULL CHECK (provider = 'WIKIDATA'),
    external_id TEXT NOT NULL,
    PRIMARY KEY (provider, external_id),
    FOREIGN KEY (provider, external_id) REFERENCES catalog_metadata(provider, external_id)
);

CREATE TABLE candidate_refresh (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    attempted_at TIMESTAMPTZ NOT NULL,
    succeeded_at TIMESTAMPTZ,
    error_code TEXT CHECK (error_code = 'SOURCE_UNAVAILABLE')
);

-- O filtro já respeita desinteresse; os comandos de feedback pertencem a M3.2.
CREATE TABLE recommendation_feedback (
    movie_id UUID PRIMARY KEY REFERENCES movie(id),
    kind TEXT NOT NULL CHECK (kind = 'NOT_INTERESTED'),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL CHECK (version >= 0)
);

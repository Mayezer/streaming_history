CREATE TABLE catalog_metadata (
    provider TEXT NOT NULL CHECK (provider = 'WIKIDATA'),
    external_id TEXT NOT NULL CHECK (external_id ~ '^Q[1-9][0-9]{0,14}$'),
    document JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    schema_version INTEGER NOT NULL DEFAULT 1 CHECK (schema_version = 1),
    PRIMARY KEY (provider, external_id),
    CHECK (expires_at > fetched_at),
    CHECK (jsonb_typeof(document) = 'object' AND document ? 'title' AND document ? 'id'
        AND jsonb_typeof(document->'title') = 'string' AND jsonb_typeof(document->'id') = 'string'
        AND document->>'id' = external_id AND length(document->>'title') BETWEEN 1 AND 1000)
);

CREATE TABLE movie_external_identity (
    movie_id UUID NOT NULL REFERENCES movie(id) ON DELETE RESTRICT,
    provider TEXT NOT NULL CHECK (provider = 'WIKIDATA'),
    media_type TEXT NOT NULL CHECK (media_type = 'MOVIE'),
    external_id TEXT NOT NULL CHECK (external_id ~ '^Q[1-9][0-9]{0,14}$'),
    PRIMARY KEY (movie_id, provider),
    UNIQUE (provider, media_type, external_id)
);

-- Títulos fornecidos pelo usuário prevalecem; metadados CC0 continuam identificados como externos.
CREATE VIEW movie_catalog_display AS
SELECT m.id, coalesce(m.user_title, c.document->>'title', e.external_id) AS user_title,
    coalesce(m.user_year, (c.document->>'year')::integer) AS user_year
FROM movie m
LEFT JOIN movie_external_identity e ON e.movie_id = m.id AND e.provider = 'WIKIDATA'
LEFT JOIN catalog_metadata c ON c.provider = e.provider AND c.external_id = e.external_id;

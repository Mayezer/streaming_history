CREATE TABLE personal_rating (
    movie_id UUID PRIMARY KEY REFERENCES movie(id),
    score_tenths SMALLINT NOT NULL CHECK (score_tenths BETWEEN 0 AND 100),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL CHECK (version >= 0)
);

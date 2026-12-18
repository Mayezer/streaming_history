-- Fundação da identidade local; eventos e demais tabelas entram nos próximos marcos.
-- UUID é fornecido pela aplicação. Título/ano não identificam uma obra unicamente.
CREATE TABLE movie (
    id UUID PRIMARY KEY,
    user_title TEXT,
    user_year SMALLINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT movie_title_not_blank CHECK (user_title IS NULL OR length(btrim(user_title)) > 0),
    CONSTRAINT movie_year_positive CHECK (user_year IS NULL OR user_year > 0),
    CONSTRAINT movie_version_nonnegative CHECK (version >= 0)
);

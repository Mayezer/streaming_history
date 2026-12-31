CREATE TABLE film_synopsis (
    external_id text PRIMARY KEY CHECK (external_id ~ '^Q[1-9][0-9]{0,14}$'),
    text_content text CHECK (length(text_content) BETWEEN 1 AND 20000),
    language text CHECK (language IN ('pt', 'en')),
    source_title text CHECK (length(source_title) BETWEEN 1 AND 500),
    source_revision bigint CHECK (source_revision > 0),
    license text CHECK (license = 'CC BY-SA 4.0'),
    policy_version text NOT NULL DEFAULT 'wikipedia-plot-v1' CHECK (policy_version = 'wikipedia-plot-v1'),
    fetched_at timestamptz,
    expires_at timestamptz,
    attempted_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    state text NOT NULL CHECK (state IN ('READY', 'MISSING', 'UNAVAILABLE', 'UNLICENSED')),
    CHECK ((text_content IS NULL AND language IS NULL AND source_title IS NULL AND source_revision IS NULL
            AND license IS NULL AND fetched_at IS NULL AND expires_at IS NULL)
        OR (text_content IS NOT NULL AND language IS NOT NULL AND source_title IS NOT NULL
            AND source_revision IS NOT NULL AND license IS NOT NULL AND fetched_at IS NOT NULL
            AND expires_at IS NOT NULL AND expires_at > fetched_at)),
    CHECK (state <> 'READY' OR text_content IS NOT NULL)
);

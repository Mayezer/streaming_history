CREATE TABLE poster_asset (
    checksum text PRIMARY KEY CHECK (checksum ~ '^[0-9a-f]{64}$'),
    byte_size integer NOT NULL CHECK (byte_size BETWEEN 1 AND 8388608),
    width integer NOT NULL CHECK (width BETWEEN 1 AND 640),
    height integer NOT NULL CHECK (height BETWEEN 1 AND 960),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE film_poster (
    external_id text PRIMARY KEY CHECK (external_id ~ '^Q[1-9][0-9]{0,14}$'),
    checksum text REFERENCES poster_asset(checksum) ON DELETE RESTRICT,
    source_file text,
    source_url text,
    author text,
    license text,
    license_url text,
    kind text CHECK (kind IN ('POSTER', 'IMAGE')),
    fetched_at timestamptz,
    attempted_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    state text NOT NULL CHECK (state IN ('READY', 'MISSING', 'UNAVAILABLE', 'UNLICENSED', 'REMOVED')),
    CHECK (checksum IS NULL OR (source_file IS NOT NULL AND source_url IS NOT NULL AND author IS NOT NULL
        AND license IS NOT NULL AND license_url IS NOT NULL AND kind IS NOT NULL AND fetched_at IS NOT NULL))
);

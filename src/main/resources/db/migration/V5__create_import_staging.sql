CREATE TABLE import_scope (
    source TEXT NOT NULL CHECK (source = 'NETFLIX'),
    code TEXT NOT NULL CHECK (code ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,99}$'),
    PRIMARY KEY (source, code)
);

CREATE TABLE import_batch (
    id UUID PRIMARY KEY,
    source TEXT NOT NULL CHECK (source = 'NETFLIX'),
    source_scope TEXT NOT NULL,
    format_version TEXT NOT NULL CHECK (format_version = 'netflix-viewing-history/v1'),
    parser_version TEXT NOT NULL,
    file_sha256 TEXT NOT NULL CHECK (file_sha256 ~ '^[0-9a-f]{64}$'),
    state TEXT NOT NULL DEFAULT 'RECEIVED' CHECK (state = 'RECEIVED'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT current_timestamp,
    FOREIGN KEY (source, source_scope) REFERENCES import_scope(source, code) ON DELETE RESTRICT,
    UNIQUE (source, source_scope, file_sha256)
);

CREATE TABLE import_item (
    id UUID PRIMARY KEY,
    batch_id UUID NOT NULL REFERENCES import_batch(id) ON DELETE RESTRICT,
    row_number INTEGER NOT NULL CHECK (row_number BETWEEN 2 AND 50001),
    original_title TEXT NOT NULL,
    search_title TEXT NOT NULL,
    original_date_text TEXT NOT NULL,
    observed_date DATE NULL,
    time_precision TEXT NOT NULL DEFAULT 'DATE' CHECK (time_precision = 'DATE'),
    completion TEXT NOT NULL DEFAULT 'UNKNOWN' CHECK (completion = 'UNKNOWN'),
    state TEXT NOT NULL CHECK (state IN ('WAITING', 'REJECTED')),
    reason TEXT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (batch_id, row_number),
    CHECK ((state = 'WAITING' AND observed_date IS NOT NULL AND observed_date BETWEEN DATE '2000-01-01' AND DATE '2099-12-31'
        AND length(original_title) BETWEEN 1 AND 500 AND length(search_title) > 0 AND reason IS NULL)
        OR (state = 'REJECTED' AND reason IS NOT NULL AND length(reason) > 0))
);

CREATE TABLE platform (
    id UUID PRIMARY KEY,
    slug TEXT NOT NULL UNIQUE,
    display_name TEXT NOT NULL,
    CHECK (length(btrim(display_name)) BETWEEN 1 AND 100)
);

-- Guarda o nonce mesmo depois da exclusão; reenviar o formulário não ressuscita a sessão.
CREATE TABLE viewing_command (
    command_id UUID PRIMARY KEY,
    viewing_event_id UUID NOT NULL UNIQUE,
    movie_id UUID NOT NULL REFERENCES movie(id)
);

CREATE TABLE viewing_event (
    id UUID PRIMARY KEY,
    command_id UUID UNIQUE REFERENCES viewing_command(command_id),
    movie_id UUID NOT NULL REFERENCES movie(id),
    observed_date DATE NOT NULL,
    local_time TIME,
    utc_offset_minutes SMALLINT,
    zone_id TEXT,
    occurred_at TIMESTAMPTZ,
    time_precision TEXT NOT NULL,
    platform_id UUID REFERENCES platform(id),
    completion TEXT NOT NULL CHECK (completion IN ('COMPLETED', 'INCOMPLETE', 'UNKNOWN')),
    origin TEXT NOT NULL CHECK (origin = 'MANUAL'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT viewing_time_consistent CHECK (
        (time_precision = 'DATE' AND local_time IS NULL AND utc_offset_minutes IS NULL
            AND zone_id IS NULL AND occurred_at IS NULL)
        OR (time_precision = 'LOCAL_TIME' AND local_time IS NOT NULL
            AND utc_offset_minutes IS NULL AND occurred_at IS NULL)
        OR (time_precision = 'INSTANT' AND local_time IS NOT NULL
            AND utc_offset_minutes BETWEEN -1080 AND 1080 AND utc_offset_minutes IS NOT NULL
            AND occurred_at IS NOT NULL
            AND occurred_at = ((observed_date + local_time) AT TIME ZONE 'UTC')
                - make_interval(mins => utc_offset_minutes))
    )
);

CREATE INDEX viewing_movie_date ON viewing_event(movie_id, observed_date DESC, id);
CREATE INDEX viewing_date ON viewing_event(observed_date, id);
CREATE INDEX viewing_platform_date ON viewing_event(platform_id, observed_date);

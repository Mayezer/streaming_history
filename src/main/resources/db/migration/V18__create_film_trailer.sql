CREATE TABLE film_trailer (
    movie_id uuid PRIMARY KEY REFERENCES movie(id) ON DELETE CASCADE,
    video_id text NOT NULL CHECK (video_id ~ '^[A-Za-z0-9_-]{11}$'),
    video_title text NOT NULL CHECK (length(video_title) BETWEEN 1 AND 500),
    channel_name text NOT NULL CHECK (length(channel_name) BETWEEN 1 AND 200),
    language text NOT NULL CHECK (language IN ('pt', 'en', 'und')),
    kind text NOT NULL CHECK (kind IN ('TRAILER', 'TEASER')),
    official boolean,
    checked_at timestamptz NOT NULL,
    policy_version text NOT NULL DEFAULT 'youtube-reviewed-v1' CHECK (policy_version = 'youtube-reviewed-v1')
);

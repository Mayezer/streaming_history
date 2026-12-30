CREATE TABLE recommendation_preference (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    profile jsonb NOT NULL CHECK (jsonb_typeof(profile) = 'object'),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0)
);
INSERT INTO recommendation_preference (profile) VALUES
    ('{"version":"declared-genres-v1","genres":["Q157443","Q172980","Q188473","Q200092","Q369747","Q471839"]}');

ALTER TABLE recommendation_interest DROP CONSTRAINT recommendation_interest_strategy_check;
ALTER TABLE recommendation_interest ADD CONSTRAINT recommendation_interest_strategy_check
    CHECK (strategy IN ('content-v1', 'content-v2', 'content-v3') OR strategy ~ '^ridge-v[1-6]-[0-9a-f]{16}$');

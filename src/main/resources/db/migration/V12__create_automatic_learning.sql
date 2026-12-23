CREATE TABLE recommendation_learning (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO recommendation_learning(singleton, enabled) VALUES (TRUE, FALSE);

ALTER TABLE recommendation_interest DROP CONSTRAINT recommendation_interest_strategy_check;
ALTER TABLE recommendation_interest ADD CONSTRAINT recommendation_interest_strategy_check
    CHECK (strategy = 'content-v1' OR strategy ~ '^ridge-v[12]-[0-9a-f]{16}$');

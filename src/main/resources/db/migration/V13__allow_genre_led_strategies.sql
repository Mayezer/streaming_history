ALTER TABLE recommendation_interest DROP CONSTRAINT recommendation_interest_strategy_check;
ALTER TABLE recommendation_interest ADD CONSTRAINT recommendation_interest_strategy_check
    CHECK (strategy IN ('content-v1', 'content-v2') OR strategy ~ '^ridge-v[1-4]-[0-9a-f]{16}$');

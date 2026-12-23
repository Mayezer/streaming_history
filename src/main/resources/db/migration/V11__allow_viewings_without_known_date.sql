ALTER TABLE viewing_event ALTER COLUMN observed_date DROP NOT NULL;
ALTER TABLE viewing_event ADD CONSTRAINT viewing_date_consistent CHECK (
    (time_precision = 'UNKNOWN' AND observed_date IS NULL AND local_time IS NULL
        AND utc_offset_minutes IS NULL AND zone_id IS NULL AND occurred_at IS NULL)
    OR (time_precision IN ('DATE', 'LOCAL_TIME', 'INSTANT') AND observed_date IS NOT NULL)
);
ALTER TABLE viewing_event DROP CONSTRAINT viewing_time_consistent;
ALTER TABLE viewing_event ADD CONSTRAINT viewing_time_consistent CHECK (
    (time_precision = 'UNKNOWN' AND observed_date IS NULL AND local_time IS NULL
        AND utc_offset_minutes IS NULL AND zone_id IS NULL AND occurred_at IS NULL)
    OR (time_precision = 'DATE' AND local_time IS NULL AND utc_offset_minutes IS NULL
        AND zone_id IS NULL AND occurred_at IS NULL)
    OR (time_precision = 'LOCAL_TIME' AND local_time IS NOT NULL
        AND utc_offset_minutes IS NULL AND occurred_at IS NULL)
    OR (time_precision = 'INSTANT' AND local_time IS NOT NULL
        AND utc_offset_minutes BETWEEN -1080 AND 1080 AND utc_offset_minutes IS NOT NULL
        AND occurred_at IS NOT NULL
        AND occurred_at = ((observed_date + local_time) AT TIME ZONE 'UTC')
            - make_interval(mins => utc_offset_minutes))
);

ALTER TABLE import_batch DROP CONSTRAINT import_batch_state_check;
ALTER TABLE import_batch ADD CONSTRAINT import_batch_state_check CHECK (state IN
    ('RECEIVED', 'PROCESSING', 'AWAITING_REVIEW', 'COMPLETED', 'COMPLETED_WITH_ISSUES', 'FAILED', 'INTERRUPTED'));
ALTER TABLE import_batch ADD COLUMN last_error TEXT;
ALTER TABLE import_batch ADD COLUMN normalization_version TEXT NOT NULL DEFAULT 'netflix-original/1';

ALTER TABLE viewing_event DROP CONSTRAINT viewing_event_origin_check;
ALTER TABLE viewing_event ADD CONSTRAINT viewing_event_origin_check CHECK (origin IN ('MANUAL', 'IMPORTED'));

CREATE TABLE source_record (
    id UUID PRIMARY KEY,
    source TEXT NOT NULL,
    source_scope TEXT NOT NULL,
    source_fingerprint TEXT NOT NULL CHECK (source_fingerprint ~ '^[0-9a-f]{64}$'),
    viewing_event_id UUID REFERENCES viewing_event(id) ON DELETE SET NULL,
    suppressed BOOLEAN NOT NULL DEFAULT false,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT current_timestamp,
    FOREIGN KEY (source, source_scope) REFERENCES import_scope(source, code),
    CHECK ((suppressed AND viewing_event_id IS NULL) OR (NOT suppressed AND viewing_event_id IS NOT NULL))
);
CREATE INDEX source_record_fingerprint ON source_record(source, source_scope, source_fingerprint);
CREATE INDEX source_record_event ON source_record(viewing_event_id);

ALTER TABLE import_item DROP CONSTRAINT import_item_state_check;
ALTER TABLE import_item DROP CONSTRAINT import_item_check;
ALTER TABLE import_item ADD COLUMN source_record_id UUID REFERENCES source_record(id);
ALTER TABLE import_item ADD CONSTRAINT import_item_state_check CHECK (state IN
    ('WAITING', 'PENDING_MATCH', 'PENDING_DUPLICATE', 'CONFLICT', 'ADDED', 'LINKED_EXISTING', 'DUPLICATE', 'REJECTED', 'IGNORED'));
ALTER TABLE import_item ADD CONSTRAINT import_item_valid_check CHECK (
    (state IN ('REJECTED', 'IGNORED') AND length(reason) > 0 AND reason IS NOT NULL)
    OR (state NOT IN ('REJECTED', 'IGNORED') AND observed_date IS NOT NULL
        AND observed_date BETWEEN DATE '2000-01-01' AND DATE '2099-12-31'
        AND length(search_title) BETWEEN 1 AND 500));
ALTER TABLE import_item ADD CONSTRAINT import_item_receipt_check CHECK (
    (state IN ('ADDED', 'LINKED_EXISTING', 'DUPLICATE')) = (source_record_id IS NOT NULL));
CREATE INDEX import_item_pending ON import_item(batch_id, state, row_number);
CREATE INDEX import_item_receipt ON import_item(source_record_id);
CREATE INDEX import_item_overlap ON import_item(batch_id, md5(lower(btrim(original_title))), observed_date);

-- A exclusão também é segura fora do formulário: nenhuma origem pode ressuscitar o evento.
CREATE FUNCTION suppress_viewing_sources() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    UPDATE source_record SET suppressed = true, viewing_event_id = NULL, version = version + 1
        WHERE viewing_event_id = OLD.id;
    RETURN OLD;
END;
$$;
CREATE TRIGGER suppress_viewing_sources BEFORE DELETE ON viewing_event
    FOR EACH ROW EXECUTE FUNCTION suppress_viewing_sources();

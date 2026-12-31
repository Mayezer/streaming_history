package com.mayezer.streaminghistory.media;

import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.mayezer.streaminghistory.media.WikipediaSynopsisClient.Synopsis;

@Repository
public class SynopsisRepository {
    record Entry(Synopsis synopsis, Instant fetchedAt, Instant expiresAt, Instant attemptedAt, String state) {}
    private final JdbcTemplate jdbc;
    public SynopsisRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Entry> find(String id) {
        return jdbc.query("SELECT * FROM film_synopsis WHERE external_id = ?", (rs, n) -> {
            var text = rs.getString("text_content");
            return new Entry(text == null ? null : new Synopsis(text, rs.getString("language"), rs.getString("source_title"), rs.getLong("source_revision")),
                    rs.getTimestamp("fetched_at") == null ? null : rs.getTimestamp("fetched_at").toInstant(),
                    rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("attempted_at").toInstant(), rs.getString("state"));
        }, id).stream().findFirst();
    }

    void save(String id, Synopsis source) {
        jdbc.update("""
                INSERT INTO film_synopsis(external_id, text_content, language, source_title, source_revision, license,
                    fetched_at, expires_at, state) VALUES (?, ?, ?, ?, ?, 'CC BY-SA 4.0', CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP + interval '30 days', 'READY')
                ON CONFLICT (external_id) DO UPDATE SET text_content = EXCLUDED.text_content, language = EXCLUDED.language,
                    source_title = EXCLUDED.source_title, source_revision = EXCLUDED.source_revision, license = EXCLUDED.license,
                    fetched_at = EXCLUDED.fetched_at, expires_at = EXCLUDED.expires_at, attempted_at = CURRENT_TIMESTAMP, state = 'READY'
                """, id, source.text(), source.language(), source.title(), source.revision());
    }

    void state(String id, String state) {
        // Keep a prior permitted copy only on a transport/provider failure.
        jdbc.update("""
                INSERT INTO film_synopsis(external_id, state) VALUES (?, ?)
                ON CONFLICT (external_id) DO UPDATE SET state = EXCLUDED.state, attempted_at = CURRENT_TIMESTAMP,
                    text_content = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.text_content END,
                    language = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.language END,
                    source_title = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.source_title END,
                    source_revision = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.source_revision END,
                    license = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.license END,
                    fetched_at = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.fetched_at END,
                    expires_at = CASE WHEN EXCLUDED.state = 'UNAVAILABLE' THEN film_synopsis.expires_at END
                """, id, state);
    }
}

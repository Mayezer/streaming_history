package com.mayezer.streaminghistory.availability;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;

@Repository
public class AvailabilityRepository {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    public AvailabilityRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Map<String, Entry> cached(List<String> ids) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        if (ids.isEmpty()) return entries;
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        jdbc.query("SELECT * FROM watch_availability WHERE country = 'BR' AND source = 'MOVIE_OF_THE_NIGHT' AND external_id IN (" + placeholders + ")",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    String document = rs.getString("document");
                    entries.put(rs.getString("external_id"), new Entry(document == null ? null : JSON.readValue(document, Result.class),
                            rs.getTimestamp("fetched_at") == null ? null : rs.getTimestamp("fetched_at").toInstant(),
                            rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                            rs.getTimestamp("attempted_at").toInstant(), rs.getString("error_code")));
                }, ids.toArray());
        return entries;
    }

    public void save(String id, Entry entry) {
        jdbc.update("""
                INSERT INTO watch_availability(external_id, country, source, document, fetched_at, expires_at, attempted_at, error_code)
                VALUES (?, 'BR', 'MOVIE_OF_THE_NIGHT', CAST(? AS jsonb), ?, ?, ?, ?)
                ON CONFLICT (external_id, country, source) DO UPDATE SET
                    document = COALESCE(EXCLUDED.document, watch_availability.document),
                    fetched_at = COALESCE(EXCLUDED.fetched_at, watch_availability.fetched_at),
                    expires_at = COALESCE(EXCLUDED.expires_at, watch_availability.expires_at),
                    attempted_at = EXCLUDED.attempted_at, error_code = EXCLUDED.error_code
                WHERE EXCLUDED.attempted_at >= watch_availability.attempted_at
                """, id, entry.result() == null ? null : JSON.writeValueAsString(entry.result()),
                entry.fetchedAt() == null ? null : Timestamp.from(entry.fetchedAt()),
                entry.expiresAt() == null ? null : Timestamp.from(entry.expiresAt()),
                Timestamp.from(entry.attemptedAt()), entry.errorCode());
    }
}

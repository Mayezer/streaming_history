package com.mayezer.streaminghistory.media;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PosterRepository {
    public record Entry(String checksum, String sourceFile, String sourceUrl, String author, String license,
            String licenseUrl, String kind, Instant fetchedAt, Instant attemptedAt, String state) {}
    private final JdbcTemplate jdbc;
    public PosterRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Entry> find(String id) {
        return jdbc.query("SELECT * FROM film_poster WHERE external_id = ?", (rs, n) -> new Entry(rs.getString("checksum"),
                rs.getString("source_file"), rs.getString("source_url"), rs.getString("author"), rs.getString("license"),
                rs.getString("license_url"), rs.getString("kind"), rs.getTimestamp("fetched_at") == null ? null : rs.getTimestamp("fetched_at").toInstant(),
                rs.getTimestamp("attempted_at").toInstant(), rs.getString("state")), id).stream().findFirst();
    }

    @Transactional
    public void save(String id, String checksum, PosterImage image, String file, CommonsArtworkClient.Artwork source, String kind) {
        jdbc.update("INSERT INTO poster_asset(checksum, byte_size, width, height) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
                checksum, image.bytes().length, image.width(), image.height());
        jdbc.update("""
                INSERT INTO film_poster(external_id, checksum, source_file, source_url, author, license, license_url, kind, fetched_at, state)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, 'READY')
                ON CONFLICT (external_id) DO UPDATE SET checksum = EXCLUDED.checksum, source_file = EXCLUDED.source_file,
                    source_url = EXCLUDED.source_url, author = EXCLUDED.author, license = EXCLUDED.license,
                    license_url = EXCLUDED.license_url, kind = EXCLUDED.kind, fetched_at = EXCLUDED.fetched_at,
                    attempted_at = CURRENT_TIMESTAMP, state = 'READY'
                """, id, checksum, file, source.sourceUrl(), source.author(), source.license(), source.licenseUrl(), kind);
    }

    void state(String id, String state, Instant attemptedAt) {
        jdbc.update("""
                INSERT INTO film_poster(external_id, state, attempted_at) VALUES (?, ?, ?)
                ON CONFLICT (external_id) DO UPDATE SET state = EXCLUDED.state, attempted_at = EXCLUDED.attempted_at
                """, id, state, Timestamp.from(attemptedAt));
    }

    boolean referenced(String checksum) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM film_poster WHERE checksum = ?)", Boolean.class, checksum));
    }
}

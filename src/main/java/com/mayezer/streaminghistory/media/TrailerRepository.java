package com.mayezer.streaminghistory.media;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TrailerRepository {
    public record Link(String videoId, String title, String channel, String language, String kind,
            Boolean official, Instant checkedAt) {}
    private final JdbcTemplate jdbc;
    public TrailerRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Optional<Boolean> rated(UUID movie) {
        return jdbc.query("SELECT r.movie_id IS NOT NULL FROM movie m LEFT JOIN personal_rating r ON r.movie_id = m.id WHERE m.id = ?",
                (rs, n) -> rs.getBoolean(1), movie).stream().findFirst();
    }

    Optional<Link> find(UUID movie) {
        return jdbc.query("SELECT * FROM film_trailer WHERE movie_id = ?", (rs, n) -> new Link(
                rs.getString("video_id"), rs.getString("video_title"), rs.getString("channel_name"),
                rs.getString("language"), rs.getString("kind"), rs.getObject("official", Boolean.class),
                rs.getTimestamp("checked_at").toInstant()), movie).stream().findFirst();
    }

    int save(UUID movie, Link link) {
        return jdbc.update("""
                INSERT INTO film_trailer(movie_id, video_id, video_title, channel_name, language, kind, official, checked_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (movie_id) DO UPDATE SET video_id = EXCLUDED.video_id, video_title = EXCLUDED.video_title,
                    channel_name = EXCLUDED.channel_name, language = EXCLUDED.language, kind = EXCLUDED.kind,
                    official = EXCLUDED.official, checked_at = EXCLUDED.checked_at
                WHERE EXCLUDED.checked_at >= film_trailer.checked_at
                """, movie, link.videoId(), link.title(), link.channel(), link.language(), link.kind(), link.official(),
                java.sql.Timestamp.from(link.checkedAt()));
    }
}

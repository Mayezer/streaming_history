package com.mayezer.streaminghistory.ratings;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RatingRepository {
    private final JdbcTemplate jdbc;

    public RatingRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<PersonalRating> find(UUID movieId, boolean lock) {
        return jdbc.query("""
                SELECT m.id, m.version, r.score_tenths, r.updated_at FROM movie m
                LEFT JOIN personal_rating r ON r.movie_id = m.id WHERE m.id = ?
                """ + (lock ? " FOR UPDATE OF m" : ""), (rs, n) -> new PersonalRating(
                rs.getObject("id", UUID.class), rs.getObject("score_tenths", Integer.class),
                rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toInstant(),
                rs.getLong("version")), movieId).stream().findFirst();
    }

    public void save(UUID movieId, int score, long version) {
        jdbc.update("""
                INSERT INTO personal_rating (movie_id, score_tenths, version) VALUES (?, ?, ?)
                ON CONFLICT (movie_id) DO UPDATE SET score_tenths = EXCLUDED.score_tenths,
                    version = EXCLUDED.version, updated_at = CURRENT_TIMESTAMP
                """, movieId, score, version);
    }

    public void delete(UUID movieId) { jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", movieId); }

    public void advanceVersion(UUID movieId) {
        // A revisão sobrevive à remoção da nota para rejeitar formulários antigos após recriação.
        jdbc.update("UPDATE movie SET version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ?", movieId);
    }
}

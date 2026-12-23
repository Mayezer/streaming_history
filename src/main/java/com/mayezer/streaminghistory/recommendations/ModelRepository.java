package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ModelRepository {
    public record Stored(byte[] artifact, String sha256, Instant activatedAt) {}
    private final JdbcTemplate jdbc;
    public ModelRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Stored> active() {
        return jdbc.query("SELECT artifact, sha256, activated_at FROM recommendation_model WHERE singleton",
                (rs, n) -> new Stored(rs.getBytes("artifact"), rs.getString("sha256"),
                        rs.getTimestamp("activated_at").toInstant())).stream().findFirst();
    }

    public void activate(byte[] artifact, String sha256) {
        jdbc.update("""
                INSERT INTO recommendation_model(singleton, artifact, sha256) VALUES (TRUE, ?, ?)
                ON CONFLICT (singleton) DO UPDATE SET artifact = EXCLUDED.artifact,
                    sha256 = EXCLUDED.sha256, activated_at = clock_timestamp()
                """, artifact, sha256);
    }

    public void deactivate() { jdbc.update("DELETE FROM recommendation_model WHERE singleton"); }

    public boolean automaticEnabled() {
        return jdbc.queryForObject("SELECT enabled FROM recommendation_learning WHERE singleton", Boolean.class);
    }

    public boolean lockAutomaticEnabled() {
        return jdbc.queryForObject("SELECT enabled FROM recommendation_learning WHERE singleton FOR UPDATE", Boolean.class);
    }

    public void automaticEnabled(boolean enabled) {
        jdbc.update("UPDATE recommendation_learning SET enabled = ?, updated_at = clock_timestamp() WHERE singleton", enabled);
    }
}

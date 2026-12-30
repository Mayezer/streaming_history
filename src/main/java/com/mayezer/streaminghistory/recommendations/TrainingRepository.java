package com.mayezer.streaminghistory.recommendations;

import java.sql.Date;
import java.util.Arrays;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import static com.mayezer.streaminghistory.recommendations.TrainingDataset.*;

@Repository
public class TrainingRepository {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    public TrainingRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Inputs inputs() {
        var personal = jdbc.query("""
                SELECT m.id, e.external_id, r.score_tenths, r.updated_at AS rating_updated_at,
                    EXISTS (SELECT 1 FROM recommendation_feedback f WHERE f.movie_id = m.id AND f.kind = 'NOT_INTERESTED') AS not_interested,
                    ARRAY(SELECT v.observed_date FROM viewing_event v WHERE v.movie_id = m.id ORDER BY v.observed_date, v.id) AS dates
                FROM movie m
                LEFT JOIN movie_external_identity e ON e.movie_id = m.id AND e.provider = 'WIKIDATA'
                LEFT JOIN personal_rating r ON r.movie_id = m.id
                ORDER BY m.id
                """, (rs, n) -> new Personal(rs.getObject("id", UUID.class), rs.getString("external_id"),
                        rs.getObject("score_tenths", Integer.class), rs.getTimestamp("rating_updated_at") == null ? null
                                : rs.getTimestamp("rating_updated_at").toInstant(),
                        Arrays.stream((Date[]) rs.getArray("dates").getArray()).map(d -> d == null ? null : d.toLocalDate()).toList(),
                        rs.getBoolean("not_interested")));
        var catalog = jdbc.query("""
                SELECT c.document, c.fetched_at, c.expires_at, m.user_year FROM catalog_metadata c
                LEFT JOIN movie_external_identity e ON e.provider = c.provider AND e.external_id = c.external_id
                LEFT JOIN movie m ON m.id = e.movie_id
                WHERE c.provider = 'WIKIDATA' AND (e.movie_id IS NOT NULL
                    OR EXISTS (SELECT 1 FROM candidate_pool p WHERE p.provider = c.provider AND p.external_id = c.external_id))
                ORDER BY c.external_id
                """, (rs, n) -> {
            var film = JSON.readValue(rs.getString("document"), Film.class);
            var decision = RecommendationEligibility.assess(film.year(), rs.getObject("user_year", Integer.class));
            return new Metadata(film.id(), film.revision(), rs.getTimestamp("fetched_at").toInstant(),
                    rs.getTimestamp("expires_at").toInstant(), film.genres().stream().map(g -> g.id()).toList(),
                    film.directors().stream().map(d -> d.id()).toList(),
                    decision.status == RecommendationEligibility.Status.PENDING_METADATA ? null : film.year(), film.productionCountries());
        });
        var pool = jdbc.queryForList("SELECT external_id FROM candidate_pool WHERE provider = 'WIKIDATA' ORDER BY external_id", String.class);
        long unresolved = jdbc.queryForObject("SELECT count(*) FROM import_item WHERE state IN ('WAITING', 'PENDING_MATCH', 'PENDING_DUPLICATE', 'CONFLICT')", Long.class);
        var profile = jdbc.queryForObject("SELECT profile::text FROM recommendation_preference WHERE singleton", String.class);
        return new Inputs(personal, catalog, pool, unresolved, new Omissions(0, 0, 0, 0), JSON.readValue(profile, GenreProfile.class));
    }
}

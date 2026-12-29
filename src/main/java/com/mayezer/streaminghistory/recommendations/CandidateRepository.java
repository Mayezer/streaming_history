package com.mayezer.streaminghistory.recommendations;

import java.sql.Timestamp;
import java.sql.Date;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.history.HistoryData.Page;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;

@Repository
public class CandidateRepository {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final CatalogRepository catalog;

    public CandidateRepository(JdbcTemplate jdbc, CatalogRepository catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    public Optional<Refresh> refresh() {
        return jdbc.query("SELECT * FROM candidate_refresh", (rs, n) -> {
            Timestamp succeeded = rs.getTimestamp("succeeded_at");
            return new Refresh(rs.getTimestamp("attempted_at").toInstant(),
                    succeeded == null ? null : succeeded.toInstant(), rs.getString("error_code"));
        }).stream().findFirst();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Pool pool() {
        Instant now = Instant.now();
        var refresh = refresh().orElse(null);
        int total = jdbc.queryForObject("SELECT count(*) FROM candidate_pool", Integer.class);
        long unresolved = jdbc.queryForObject("""
                SELECT count(*) FROM import_item
                WHERE state IN ('WAITING', 'PENDING_MATCH', 'PENDING_DUPLICATE', 'CONFLICT')
                """, Long.class);
        List<Candidate> items = jdbc.query("""
                SELECT c.document, c.fetched_at, c.expires_at, e.movie_id, m.user_year, coalesce(m.version, 0) AS version
                FROM candidate_pool p
                JOIN catalog_metadata c USING (provider, external_id)
                LEFT JOIN movie_external_identity e ON e.provider = p.provider AND e.external_id = p.external_id
                    AND e.media_type = 'MOVIE'
                LEFT JOIN movie m ON m.id = e.movie_id
                WHERE NOT EXISTS (SELECT 1 FROM viewing_event v WHERE v.movie_id = e.movie_id)
                    AND NOT EXISTS (SELECT 1 FROM personal_rating r WHERE r.movie_id = e.movie_id)
                    AND NOT EXISTS (SELECT 1 FROM recommendation_feedback f
                        WHERE f.movie_id = e.movie_id AND f.kind = 'NOT_INTERESTED')
                ORDER BY p.external_id
                """, (rs, n) -> new Candidate(new Snapshot(JSON.readValue(rs.getString("document"), Film.class),
                        rs.getTimestamp("fetched_at").toInstant(), rs.getTimestamp("expires_at").toInstant()),
                        rs.getObject("movie_id", UUID.class), rs.getLong("version"), null, rs.getObject("user_year", Integer.class)));
        return new Pool(items, total, unresolved, refresh, now);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Pool rewatchPool() {
        var items = jdbc.query("""
                SELECT c.document, c.fetched_at, c.expires_at, e.movie_id, m.user_year, m.version, r.score_tenths
                FROM movie_external_identity e
                JOIN movie m ON m.id = e.movie_id
                JOIN catalog_metadata c ON c.provider = e.provider AND c.external_id = e.external_id
                LEFT JOIN personal_rating r ON r.movie_id = m.id
                WHERE e.provider = 'WIKIDATA' AND e.media_type = 'MOVIE'
                    AND (r.movie_id IS NOT NULL OR EXISTS (SELECT 1 FROM viewing_event v WHERE v.movie_id = m.id))
                    AND NOT EXISTS (SELECT 1 FROM recommendation_feedback f WHERE f.movie_id = m.id AND f.kind = 'NOT_INTERESTED')
                ORDER BY e.external_id
                """, (rs, n) -> new Candidate(new Snapshot(JSON.readValue(rs.getString("document"), Film.class),
                        rs.getTimestamp("fetched_at").toInstant(), rs.getTimestamp("expires_at").toInstant()),
                        rs.getObject("movie_id", UUID.class), rs.getLong("version"), rs.getObject("score_tenths", Integer.class),
                        rs.getObject("user_year", Integer.class)));
        return new Pool(items, items.size(), 0, null, Instant.now());
    }

    public List<Evidence> evidence() {
        return jdbc.query("""
                SELECT m.id, c.document, r.score_tenths,
                    ARRAY(SELECT v.observed_date FROM viewing_event v WHERE v.movie_id = m.id
                        ORDER BY v.observed_date, v.id) AS dates
                FROM movie m
                JOIN movie_external_identity e ON e.movie_id = m.id AND e.provider = 'WIKIDATA'
                JOIN catalog_metadata c ON c.provider = e.provider AND c.external_id = e.external_id
                LEFT JOIN personal_rating r ON r.movie_id = m.id
                WHERE r.movie_id IS NOT NULL OR EXISTS (SELECT 1 FROM viewing_event v WHERE v.movie_id = m.id)
                ORDER BY m.id
                """, (rs, n) -> new Evidence(rs.getObject("id", UUID.class),
                        JSON.readValue(rs.getString("document"), Film.class), rs.getObject("score_tenths", Integer.class),
                        Arrays.stream((Date[]) rs.getArray("dates").getArray()).map(d -> d == null ? null : d.toLocalDate()).toList()));
    }

    public Map<String, Interest> interests(String strategy) {
        return jdbc.query("SELECT * FROM recommendation_interest WHERE strategy = ?", (rs, n) ->
                new Interest(rs.getObject("id", UUID.class), rs.getString("external_id"), rs.getDouble("score"),
                        rs.getTimestamp("created_at").toInstant()), strategy).stream()
                .collect(java.util.stream.Collectors.toMap(Interest::externalId, java.util.function.Function.identity()));
    }

    public void saveInterest(String externalId, String strategy, double score) {
        jdbc.update("""
                INSERT INTO recommendation_interest(id, external_id, strategy, score) VALUES (?, ?, ?, ?)
                ON CONFLICT (strategy, external_id) DO NOTHING
                """, UUID.randomUUID(), externalId, strategy, score);
    }

    public int deleteInterest(String externalId, String strategy, UUID id) {
        return jdbc.update("DELETE FROM recommendation_interest WHERE external_id = ? AND strategy = ? AND id = ?",
                externalId, strategy, id);
    }

    public Page<Feedback> feedback(int page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM recommendation_feedback", Long.class);
        var items = jdbc.query("""
                SELECT m.id, d.user_title, d.user_year, m.version, f.updated_at
                FROM recommendation_feedback f JOIN movie m ON m.id = f.movie_id
                JOIN movie_catalog_display d ON d.id = m.id
                ORDER BY f.updated_at DESC, m.id LIMIT 25 OFFSET ?
                """, (rs, n) -> new Feedback(rs.getObject("id", UUID.class), rs.getString("user_title"),
                        rs.getObject("user_year", Integer.class), rs.getLong("version"),
                        rs.getTimestamp("updated_at").toInstant()), (long) page * 25);
        return new Page<>(items, page, total);
    }

    public UUID feedbackMovie(String externalId) {
        if (catalog.snapshot(externalId).isEmpty()) throw new HistoryProblem(404, "Filme não encontrado no catálogo local.");
        return catalog.associate(externalId, null);
    }

    public Feedback lockFeedback(UUID movieId) {
        return jdbc.query("""
                SELECT m.id, m.version, f.updated_at FROM movie m
                LEFT JOIN recommendation_feedback f ON f.movie_id = m.id
                WHERE m.id = ? FOR UPDATE OF m
                """, (rs, n) -> new Feedback(movieId, null, null, rs.getLong("version"),
                        rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toInstant()),
                movieId).stream().findFirst().orElseThrow(() -> new HistoryProblem(404, "Filme não encontrado."));
    }

    public void saveFeedback(UUID movieId, long version) {
        jdbc.update("INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES (?, 'NOT_INTERESTED', ?)", movieId, version);
        advanceVersion(movieId);
    }

    public void deleteFeedback(UUID movieId) {
        jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", movieId);
        advanceVersion(movieId);
    }

    private void advanceVersion(UUID movieId) {
        // A revisão sobrevive ao desfazer para impedir que um formulário antigo recrie o feedback.
        jdbc.update("UPDATE movie SET version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = ?", movieId);
    }

    @Transactional
    public void replace(List<Film> films, Instant attemptedAt) {
        Instant fetchedAt = Instant.now();
        jdbc.update("DELETE FROM candidate_pool");
        for (Film film : films) {
            catalog.save(new Snapshot(film, fetchedAt, fetchedAt.plus(Duration.ofHours(24))));
            jdbc.update("INSERT INTO candidate_pool(provider, external_id) VALUES ('WIKIDATA', ?)", film.id());
        }
        jdbc.update("""
                INSERT INTO candidate_refresh(singleton, attempted_at, succeeded_at)
                VALUES (TRUE, ?, ?) ON CONFLICT (singleton) DO UPDATE
                SET attempted_at = EXCLUDED.attempted_at, succeeded_at = EXCLUDED.succeeded_at, error_code = NULL
                """, Timestamp.from(attemptedAt), Timestamp.from(fetchedAt));
    }

    public void failed(Instant attemptedAt) {
        jdbc.update("""
                INSERT INTO candidate_refresh(singleton, attempted_at, error_code)
                VALUES (TRUE, ?, 'SOURCE_UNAVAILABLE') ON CONFLICT (singleton) DO UPDATE
                SET attempted_at = EXCLUDED.attempted_at, error_code = EXCLUDED.error_code
                """, Timestamp.from(attemptedAt));
    }
}

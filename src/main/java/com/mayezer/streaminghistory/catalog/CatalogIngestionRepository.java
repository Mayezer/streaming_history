package com.mayezer.streaminghistory.catalog;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.PreferencePolicy;
import com.mayezer.streaminghistory.recommendations.RecommendationEligibility;
import tools.jackson.databind.json.JsonMapper;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;

@Repository
public class CatalogIngestionRepository {
    public record Run(UUID id, String scope, String queryVersion, String policyVersion, String state,
            int nextOffset, int pages, int received, Instant startedAt, Instant updatedAt, Instant retryAt,
            int uniqueReceived, int verified, int added, int pendingIdentity, int pendingCountry, int pendingYear,
            int blockedCountry, int blockedYear, int ready) {}
    public record Coverage(int metadata, int outsidePool, int eligible, int pendingCountry, int pendingYear,
            int blockedCountry, int blockedYear, int withGenres, int withTypes, int withArtwork,
            int withSynopsis, int withTrailer) {}
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final CatalogRepository catalog;
    public CatalogIngestionRepository(JdbcTemplate jdbc, CatalogRepository catalog) { this.jdbc = jdbc; this.catalog = catalog; }

    private List<Run> runs(String condition, Object... args) {
        return jdbc.query("""
                SELECT r.*, count(i.external_id) AS unique_received,
                    count(*) FILTER (WHERE i.outcome != 'PENDING_IDENTITY') AS verified,
                    count(*) FILTER (WHERE i.added) AS added,
                    count(*) FILTER (WHERE i.outcome = 'READY') AS ready,
                    count(*) FILTER (WHERE i.outcome = 'PENDING_IDENTITY') AS pending_identity,
                    count(*) FILTER (WHERE i.outcome = 'PENDING_COUNTRY') AS pending_country,
                    count(*) FILTER (WHERE i.outcome = 'PENDING_YEAR') AS pending_year,
                    count(*) FILTER (WHERE i.outcome = 'BLOCKED_COUNTRY') AS blocked_country,
                    count(*) FILTER (WHERE i.outcome = 'BLOCKED_YEAR') AS blocked_year
                FROM catalog_ingestion_run r LEFT JOIN catalog_ingestion_item i ON i.run_id = r.id
                """ + condition + " GROUP BY r.id ORDER BY r.started_at DESC, r.id LIMIT 20", (rs, n) -> new Run(
                rs.getObject("id", UUID.class), rs.getString("scope"), rs.getString("query_version"), rs.getString("policy_version"),
                rs.getString("state"), rs.getInt("next_offset"), rs.getInt("pages"), rs.getInt("received"),
                rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                rs.getTimestamp("retry_at") == null ? null : rs.getTimestamp("retry_at").toInstant(),
                rs.getInt("unique_received"), rs.getInt("verified"), rs.getInt("added"), rs.getInt("pending_identity"),
                rs.getInt("pending_country"), rs.getInt("pending_year"), rs.getInt("blocked_country"), rs.getInt("blocked_year"), rs.getInt("ready")), args);
    }
    public List<Run> recent() { return runs(""); }
    public Run find(UUID id) { return runs("WHERE r.id = ?", id).getFirst(); }

    @Transactional
    public Run begin(String scope, boolean restart, Instant now) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(160006)");
        if (jdbc.queryForObject("SELECT count(*) FROM catalog_ingestion_run WHERE lease_until > ?", Integer.class, Timestamp.from(now)) > 0)
            throw new HistoryProblem(409, "Já existe uma atualização em andamento. Aguarde e releia os dados locais.");
        var previous = jdbc.queryForList("SELECT attempted_at FROM candidate_refresh WHERE singleton", Timestamp.class);
        if (!previous.isEmpty() && previous.getFirst().toInstant().plusSeconds(60).isAfter(now))
            throw new HistoryProblem(429, "Aguarde um minuto entre tentativas de atualização dos candidatos.");
        var latest = runs("WHERE r.scope = ?", scope);
        Run run = latest.isEmpty() ? null : latest.getFirst();
        if (run != null && run.retryAt() != null && run.retryAt().isAfter(now))
            throw new HistoryProblem(429, "A fonte pediu uma pausa até " + run.retryAt() + ". Aguarde antes de retomar.");
        var retry = jdbc.queryForList("SELECT max(retry_at) FROM catalog_ingestion_run", Timestamp.class).getFirst();
        if (retry != null && retry.toInstant().isAfter(now))
            throw new HistoryProblem(429, "A fonte pediu uma pausa. Aguarde até " + retry.toInstant() + ".");
        if (run != null && !restart && List.of("COMPLETE", "LIMITED").contains(run.state())) return null;
        if (run == null || restart) {
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO catalog_ingestion_run(id,scope,query_version,policy_version,state,started_at,updated_at)
                    VALUES (?,?,'wikidata-direct-film-v1','country-year-1985-v2','PARTIAL',?,?)
                    """, id, scope, Timestamp.from(now), Timestamp.from(now));
            run = find(id);
        }
        jdbc.update("UPDATE catalog_ingestion_run SET state = 'PARTIAL', lease_until = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(now.plusSeconds(600)), Timestamp.from(now), run.id());
        jdbc.update("""
                INSERT INTO candidate_refresh(singleton,attempted_at) VALUES (TRUE,?)
                ON CONFLICT(singleton) DO UPDATE SET attempted_at = EXCLUDED.attempted_at
                """, Timestamp.from(now));
        return find(run.id());
    }

    public static String outcome(Film film, Integer personalYear) {
        var country = RecommendationEligibility.country(film.productionCountries());
        if (country == RecommendationEligibility.EXCLUDED_PRODUCTION_COUNTRY) return "BLOCKED_COUNTRY";
        if (country != RecommendationEligibility.ELIGIBLE) return "PENDING_COUNTRY";
        var year = RecommendationEligibility.assess(film.year(), personalYear);
        if (year == RecommendationEligibility.BEFORE_MIN_YEAR) return "BLOCKED_YEAR";
        return year == RecommendationEligibility.ELIGIBLE ? "READY" : "PENDING_YEAR";
    }

    /** Also used by the explicit BR importer inside its per-film transaction. */
    public static boolean addCandidate(JdbcTemplate jdbc, Film film) {
        var years = jdbc.queryForList("""
                SELECT m.user_year FROM movie m JOIN movie_external_identity e ON e.movie_id = m.id
                WHERE e.provider = 'WIKIDATA' AND e.external_id = ?
                """, Integer.class, film.id());
        if (!outcome(film, years.isEmpty() ? null : years.getFirst()).equals("READY")) return false;
        return jdbc.update("""
                INSERT INTO candidate_pool SELECT 'WIKIDATA', ? WHERE NOT EXISTS (
                    SELECT 1 FROM movie_external_identity e WHERE e.provider = 'WIKIDATA' AND e.external_id = ? AND (
                        EXISTS(SELECT 1 FROM viewing_event v WHERE v.movie_id = e.movie_id)
                        OR EXISTS(SELECT 1 FROM personal_rating r WHERE r.movie_id = e.movie_id)
                        OR EXISTS(SELECT 1 FROM recommendation_feedback f WHERE f.movie_id = e.movie_id)))
                ON CONFLICT DO NOTHING
                """, film.id(), film.id()) == 1;
    }

    @Transactional
    public void commitPage(Run run, WikidataClient.DiscoveryPage page, Instant now) {
        if (jdbc.update("""
                UPDATE catalog_ingestion_run SET next_offset = ?, pages = pages + 1, received = received + ?,
                    state = ?, updated_at = ?, retry_at = NULL, lease_until = ? WHERE id = ? AND next_offset = ?
                """, page.nextOffset() == null ? run.nextOffset() : page.nextOffset(), page.ids().size(),
                page.nextOffset() == null ? "COMPLETE" : page.nextOffset() >= 10000 ? "LIMITED" : "PARTIAL",
                Timestamp.from(now), Timestamp.from(now.plusSeconds(600)), run.id(), run.nextOffset()) != 1)
            throw new HistoryProblem(409, "O checkpoint mudou. Releia os dados locais.");
        var films = page.films().stream().collect(java.util.stream.Collectors.toMap(Film::id, f -> f, (a, b) -> b));
        for (String id : page.ids()) {
            Film film = films.get(id);
            String outcome = "PENDING_IDENTITY";
            boolean added = false;
            if (film != null) {
                catalog.save(new Snapshot(film, now, now.plus(Duration.ofHours(24))));
                film = catalog.snapshot(id).orElseThrow().film();
                var years = jdbc.queryForList("""
                        SELECT m.user_year FROM movie m JOIN movie_external_identity e ON e.movie_id = m.id
                        WHERE e.provider = 'WIKIDATA' AND e.external_id = ?
                        """, Integer.class, id);
                outcome = outcome(film, years.isEmpty() ? null : years.getFirst());
                added = addCandidate(jdbc, film);
            }
            jdbc.update("""
                    INSERT INTO catalog_ingestion_item VALUES (?,?,?,?) ON CONFLICT(run_id,external_id)
                    DO UPDATE SET outcome = EXCLUDED.outcome, added = catalog_ingestion_item.added OR EXCLUDED.added
                    """, run.id(), id, outcome, added);
        }
        jdbc.update("UPDATE candidate_refresh SET succeeded_at = ?, error_code = NULL WHERE singleton", Timestamp.from(now));
    }
    public void fail(UUID id, Instant retryAt, Instant now) {
        jdbc.update("UPDATE catalog_ingestion_run SET state = 'FAILED', retry_at = ?, updated_at = ? WHERE id = ?",
                Timestamp.from(retryAt), Timestamp.from(now), id);
        jdbc.update("UPDATE candidate_refresh SET error_code = 'SOURCE_UNAVAILABLE' WHERE singleton");
    }
    public void release(UUID id) { jdbc.update("UPDATE catalog_ingestion_run SET lease_until = NULL WHERE id = ?", id); }

    public Coverage coverage() {
        int[] counts = new int[12];
        jdbc.query("""
                SELECT c.document::text, m.user_year, p.external_id IS NULL AS outside,
                    EXISTS(SELECT 1 FROM film_poster fp WHERE fp.external_id = c.external_id AND fp.checksum IS NOT NULL) AS artwork,
                    EXISTS(SELECT 1 FROM film_synopsis s WHERE s.external_id = c.external_id AND s.text_content IS NOT NULL) AS synopsis,
                    EXISTS(SELECT 1 FROM film_trailer t JOIN personal_rating r USING(movie_id) WHERE t.movie_id = e.movie_id) AS trailer
                FROM catalog_metadata c LEFT JOIN candidate_pool p USING(provider,external_id)
                LEFT JOIN movie_external_identity e USING(provider,external_id)
                LEFT JOIN movie m ON m.id = e.movie_id WHERE c.provider = 'WIKIDATA'
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            Film film = JSON.readValue(rs.getString(1), Film.class);
            counts[0]++; if (rs.getBoolean(3)) counts[1]++;
            switch (outcome(film, rs.getObject(2, Integer.class))) {
                case "READY" -> counts[2]++;
                case "PENDING_COUNTRY" -> counts[3]++;
                case "PENDING_YEAR" -> counts[4]++;
                case "BLOCKED_COUNTRY" -> counts[5]++;
                case "BLOCKED_YEAR" -> counts[6]++;
            }
            if (!PreferencePolicy.CURRENT.genres(film.genres(), false).isEmpty()) counts[7]++;
            if (!PreferencePolicy.CURRENT.genres(film.genres(), true).isEmpty()) counts[8]++;
            if (rs.getBoolean("artwork")) counts[9]++;
            if (rs.getBoolean("synopsis")) counts[10]++;
            if (rs.getBoolean("trailer")) counts[11]++;
        });
        return new Coverage(counts[0], counts[1], counts[2], counts[3], counts[4], counts[5],
                counts[6], counts[7], counts[8], counts[9], counts[10], counts[11]);
    }
}

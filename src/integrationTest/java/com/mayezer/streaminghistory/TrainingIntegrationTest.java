package com.mayezer.streaminghistory;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.history.HistoryData.*;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.TrainingService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class TrainingIntegrationTest {
    @Autowired TrainingService training;
    @Autowired CatalogRepository catalog;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @MockitoSpyBean JdbcTemplate jdbc;
    @Value("${local.server.port}") int port;
    final List<UUID> movies = new ArrayList<>();
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");

    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM candidate_pool WHERE external_id BETWEEN 'Q960000' AND 'Q960999'");
        for (UUID id : movies) jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
        for (UUID id : movies) {
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM catalog_metadata WHERE external_id BETWEEN 'Q960000' AND 'Q960999'");
    }

    void metadata(int n, long revision, String genre) {
        var film = new Film("Q" + n, "PRIVATE_CATALOG_TITLE", null, 2026, null, "PRIVATE_DESCRIPTION",
                genre == null ? List.of() : List.of(new Named(genre, "PRIVATE_LABEL")), List.of(), revision, new ProductionCountries(List.of("Q155"), true));
        catalog.save(new Snapshot(film, NOW.plusSeconds(revision), NOW.plusSeconds(86400 + revision)));
    }
    UUID movie(int n, String rating) {
        UUID id = n == 0 ? history.createMovie("PRIVATE_PERSONAL_TITLE", 2026) : catalog.associate("Q" + n, null);
        movies.add(id);
        if (rating != null) ratings.save(id, rating, 0L);
        return id;
    }
    void viewing(UUID id, LocalDate date) {
        history.add(new ViewingForm(id, UUID.randomUUID(), 0L, date, null, null, null,
                Precision.DATE, null, Completion.UNKNOWN, true));
    }

    @Test void realDatabaseSnapshotPreservesNullZeroRepeatedDatesAndExcludedCandidatesWithoutWriting() {
        metadata(960001, 1, "Q10"); metadata(960002, 1, "Q10"); metadata(960003, 1, "Q10");
        UUID zero = movie(960001, "0"), unrated = movie(960002, null), dismissed = movie(960003, null);
        movie(0, "9"); movie(960004, "8");
        viewing(zero, LocalDate.of(2026, 12, 1)); viewing(zero, LocalDate.of(2026, 12, 1));
        viewing(unrated, LocalDate.of(2026, 12, 2));
        jdbc.update("INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES (?, 'NOT_INTERESTED', 0)", dismissed);
        for (int n = 960001; n <= 960003; n++) jdbc.update("INSERT INTO candidate_pool(provider, external_id) VALUES ('WIKIDATA', ?)", "Q" + n);
        var tables = List.of("movie", "viewing_event", "viewing_command", "personal_rating", "recommendation_feedback", "catalog_metadata", "candidate_pool");
        var before = tables.stream().map(t -> jdbc.queryForList("SELECT * FROM " + t)).toList();
        var data = training.snapshot();
        assertThat(data.coverage().rated()).isOne();
        assertThat(data.inputs().omissions().pending()).isEqualTo(2);
        assertThat(data.coverage().eligibleLabels()).isOne();
        assertThat(data.coverage().ratedWithoutIdentity()).isOne();
        assertThat(data.coverage().ratedWithoutMetadata()).isOne();
        assertThat(data.coverage().unratedViewed()).isOne();
        assertThat(data.coverage().eligibleCandidates()).isZero();
        assertThat(data.inputs().personal()).filteredOn(p -> p.movieId().equals(zero)).singleElement().satisfies(p -> {
            assertThat(p.scoreTenths()).isZero(); assertThat(p.ratingUpdatedAt()).isNotNull();
            assertThat(p.dates()).containsExactly(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1));
        });
        String json = JsonMapper.builder().build().writeValueAsString(data);
        assertThat(json).doesNotContain("PRIVATE_", "watch_availability", "streamingOptions", "observed_time");
        assertThat(training.snapshot().snapshotSha256()).isEqualTo(data.snapshotSha256());
        assertThat(tables.stream().map(t -> jdbc.queryForList("SELECT * FROM " + t)).toList()).isEqualTo(before);
    }

    @Test void currentSnapshotChangesAfterRatingHistoryMetadataFeedbackAndPoolCommits() {
        metadata(960001, 1, "Q10");
        UUID id = movie(960001, "0");
        String hash = training.snapshot().snapshotSha256();
        ratings.save(id, "9,5", ratings.rating(id).version());
        assertThat(training.snapshot().snapshotSha256()).isNotEqualTo(hash);
        hash = training.snapshot().snapshotSha256();
        viewing(id, LocalDate.of(2026, 12, 1));
        assertThat(training.snapshot().snapshotSha256()).isNotEqualTo(hash);
        hash = training.snapshot().snapshotSha256();
        metadata(960001, 2, "Q20");
        assertThat(training.snapshot().snapshotSha256()).isNotEqualTo(hash);
        hash = training.snapshot().snapshotSha256();
        jdbc.update("INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES (?, 'NOT_INTERESTED', 0)", id);
        assertThat(training.snapshot().snapshotSha256()).isNotEqualTo(hash);
        hash = training.snapshot().snapshotSha256();
        jdbc.update("INSERT INTO candidate_pool(provider, external_id) VALUES ('WIKIDATA', 'Q960001')");
        assertThat(training.snapshot().snapshotSha256()).isNotEqualTo(hash);
    }

    @Test void allQueriesShareAReadOnlyRepeatableReadSnapshotDuringConcurrentCommits() throws Exception {
        metadata(960001, 1, "Q10");
        UUID id = movie(960001, "0");
        var before = training.snapshot();
        String poolSql = "SELECT external_id FROM candidate_pool WHERE provider = 'WIKIDATA' ORDER BY external_id";
        try (var executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                executor.submit(() -> {
                    ratings.save(id, "10", ratings.rating(id).version());
                    metadata(960001, 2, "Q20");
                    jdbc.update("INSERT INTO candidate_pool(provider, external_id) VALUES ('WIKIDATA', 'Q960001')");
                }).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).doCallRealMethod().when(jdbc).queryForList(poolSql, String.class);
            var during = training.snapshot();
            assertThat(during.inputs()).isEqualTo(before.inputs());
            assertThat(during.snapshotSha256()).isEqualTo(before.snapshotSha256());
            var after = training.snapshot();
            assertThat(after.inputs().poolIds()).contains("Q960001");
            assertThat(after.inputs().personal()).singleElement().satisfies(p -> assertThat(p.scoreTenths()).isEqualTo(100));
            assertThat(after.inputs().catalog()).singleElement().satisfies(m -> assertThat(m.genres()).containsExactly("Q20"));
            assertThat(after.snapshotSha256()).isNotEqualTo(before.snapshotSha256());
        }
    }

    @Test void realHttpFormDownloadsVersionedPrivateJsonWithRenderedCsrf() throws Exception {
        metadata(960001, 1, "Q10"); movie(960001, "0");
        for (int i = 960002; i <= 960004; i++) metadata(i, 1, "Q10");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', '1984') WHERE external_id = 'Q960001'");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', '1985') WHERE external_id = 'Q960002'");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', 'null') WHERE external_id = 'Q960003'");
        jdbc.update("UPDATE movie SET user_year = 1984 WHERE id = ?", movie(960004, null));
        jdbc.update("INSERT INTO candidate_pool SELECT provider, external_id FROM catalog_metadata WHERE external_id BETWEEN 'Q960001' AND 'Q960004'");
        metadata(960005, 1, "Q12345"); metadata(960006, 1, "Q12346");
        var excluded = movie(960005, "9");
        var pending = movie(960006, "10");
        jdbc.update("""
                UPDATE catalog_metadata SET document = jsonb_set(document, '{productionCountries,ids}', '["Q155","Q668"]')
                WHERE external_id = 'Q960005'""");
        jdbc.update("UPDATE catalog_metadata SET document = document - 'productionCountries' WHERE external_id = 'Q960006'");
        jdbc.update("INSERT INTO candidate_pool SELECT provider, external_id FROM catalog_metadata WHERE external_id IN ('Q960005','Q960006')");
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        URI page = URI.create("http://127.0.0.1:" + port + "/api/frontend/recommendations/training");
        var response = client.send(HttpRequest.newBuilder(page).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        String token = HttpContract.csrf(response.body());
        String body = "_csrf=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
        var download = client.send(HttpRequest.newBuilder(URI.create(page + "/snapshot"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("attachment; filename=\"recommender-dataset-");
        assertThat(download.headers().firstValue("Cache-Control").orElseThrow()).isEqualTo("no-store");
        var json = JsonMapper.builder().build().readTree(download.body());
        assertThat(json.path("format").asText()).isEqualTo("recommender-dataset/v3");
        assertThat(json.path("inputs").path("poolIds").toString()).isEqualTo("[\"Q960002\"]");
        assertThat(json.path("coverage").path("eligibleCandidates").asInt()).isOne();
        assertThat(json.path("coverage").path("eligibleLabels").asInt()).isOne();
        assertThat(json.path("coverage").path("zeroRatings").asInt()).isOne();
        assertThat(json.path("inputs").path("catalog").get(0).path("confirmedYear").asInt()).isEqualTo(1984);
        assertThat(download.body()).doesNotContain("PRIVATE_", "Q960005", "Q960006", "Q12345", "Q12346",
                excluded.toString(), pending.toString());
        assertThat(json.at("/inputs/omissions/excluded").asInt()).isOne();
        assertThat(json.at("/inputs/omissions/pending").asInt()).isOne();
    }
}

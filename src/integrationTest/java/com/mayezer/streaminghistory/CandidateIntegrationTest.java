package com.mayezer.streaminghistory;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.imports.*;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.*;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"})
@AutoConfigureMockMvc
@Import(CandidateIntegrationTest.Configuration.class)
class CandidateIntegrationTest {
    @Autowired CandidateService service;
    @MockitoSpyBean CandidateRepository repository;
    @Autowired CatalogRepository catalog;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired ImportService imports;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired Environment env;
    @Autowired Stub client;
    @Autowired CatalogIngestionRepository ingestion;
    @Value("${local.server.port}") int port;
    final List<UUID> movies = new ArrayList<>();
    final String scope = "candidates-" + UUID.randomUUID();

    static Film film(int n) { return new Film("Q" + n, "Homônimo fictício", null, 2026, null, null, List.of(), List.of(), 1, new ProductionCountries(List.of("Q155"), true)); }

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean @Primary Stub candidateClient() { return new Stub(); }
    }
    static class Stub extends WikidataClient {
        List<List<Film>> pages;
        int failurePage;
        int requests;
        @Override public DiscoveryPage discoverBatch(String scope, int offset) {
            int page = offset / 20;
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            requests++;
            if (page == failurePage) throw new HistoryProblem(503, "SECRET-UPSTREAM-DATA");
            return new DiscoveryPage(pages.get(page).stream().map(Film::id).toList(), pages.get(page), page + 1 < pages.size() ? offset + 20 : null);
        }
    }

    @BeforeEach void setup() {
        client.pages = List.of(List.of(film(980001), film(980002), film(980003), film(980004), film(980005)));
        client.failurePage = -1;
        client.requests = 0;
        jdbc.update("DELETE FROM candidate_pool");
        jdbc.update("DELETE FROM candidate_refresh");
        jdbc.update("DELETE FROM catalog_ingestion_run");
    }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM candidate_pool");
        jdbc.update("DELETE FROM candidate_refresh");
        jdbc.update("DELETE FROM catalog_ingestion_run");
        jdbc.update("DELETE FROM import_item WHERE batch_id IN (SELECT id FROM import_batch WHERE source_scope = ?)", scope);
        jdbc.update("DELETE FROM import_batch WHERE source_scope = ?", scope);
        jdbc.update("DELETE FROM import_scope WHERE code = ?", scope);
        for (UUID id : movies) jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
        for (UUID id : movies) {
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM catalog_metadata WHERE external_id BETWEEN 'Q980000' AND 'Q980999'");
    }
    UUID local(String externalId) {
        UUID id = externalId == null ? history.createMovie("Homônimo fictício", 2026) : catalog.associate(externalId, null);
        movies.add(id);
        return id;
    }
    UUID viewing(UUID id, Completion completion) {
        return history.add(new ViewingForm(id, UUID.randomUUID(), 0L, LocalDate.of(2026, 12, 1),
                null, null, null, Precision.DATE, null, completion, false));
    }
    List<String> ids() { return service.pool().items().stream().map(item -> item.snapshot().film().id()).toList(); }
    void allowRefresh() { jdbc.update("UPDATE catalog_ingestion_run SET retry_at = NULL"); jdbc.update("UPDATE candidate_refresh SET attempted_at = attempted_at - interval '2 minutes', succeeded_at = succeeded_at - interval '2 minutes'"); }

    void features(int n, Named genre) {
        var film = new Film("Q" + n, "Fictício " + n, null, 2026, null, null, List.of(genre), List.of(), 2, new ProductionCountries(List.of("Q155"), true));
        Instant now = Instant.now();
        catalog.save(new Snapshot(film, now, now.plusSeconds(86400)));
    }

    @Test void dismissCreatesOnlyAnIdentityAndUndoRestoresEligibilityWithoutHttpOrProfileChanges() {
        service.refresh();
        var evidence = repository.evidence();
        var before = jdbc.queryForMap("SELECT (SELECT count(*) FROM viewing_event) AS viewings, (SELECT count(*) FROM personal_rating) AS ratings");
        service.dismiss("Q980001", 0L);
        UUID id = catalog.localId("Q980001").orElseThrow();
        movies.add(id);
        assertThat(ids()).doesNotContain("Q980001").contains("Q980002");
        var entry = service.feedback(0).items().getFirst();
        assertThat(entry.movieId()).isEqualTo(id);
        assertThat(entry.version()).isOne();
        assertThat(entry.updatedAt()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT version FROM recommendation_feedback WHERE movie_id = ?", Long.class, id)).isOne();
        service.undoFeedback(id, entry.version());
        assertThat(ids()).contains("Q980001");
        assertThat(catalog.localId("Q980001")).contains(id);
        assertThat(ratings.rating(id).version()).isEqualTo(2);
        assertThat(service.feedback(0).items()).isEmpty();
        assertThat(repository.evidence()).isEqualTo(evidence);
        assertThat(jdbc.queryForMap("SELECT (SELECT count(*) FROM viewing_event) AS viewings, (SELECT count(*) FROM personal_rating) AS ratings")).isEqualTo(before);
        assertThat(client.requests).isOne();
    }

    @Test void feedbackPreservesZeroRatingAndEveryViewingAndUndoStillExcludesWatchedMovies() {
        service.refresh();
        UUID id = local("Q980001");
        ratings.save(id, "0", 0L);
        var rating = jdbc.queryForMap("SELECT * FROM personal_rating WHERE movie_id = ?", id);
        service.dismiss("Q980001", 1L);
        viewing(id, Completion.INCOMPLETE);
        history.add(new ViewingForm(id, UUID.randomUUID(), 0L, LocalDate.of(2026, 12, 2),
                null, null, null, Precision.DATE, null, Completion.UNKNOWN, false));
        var events = jdbc.queryForList("SELECT * FROM viewing_event WHERE movie_id = ? ORDER BY id", id);
        service.undoFeedback(id, 2L);
        assertThat(jdbc.queryForMap("SELECT * FROM personal_rating WHERE movie_id = ?", id)).isEqualTo(rating);
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event WHERE movie_id = ? ORDER BY id", id)).isEqualTo(events);
        assertThat(ids()).doesNotContain("Q980001").contains("Q980002");
        assertThat(history.summary(id).total()).isEqualTo(2);
        assertThat(ratings.rating(id).scoreTenths()).isZero();
        assertThat(client.requests).isOne();
    }

    @Test void staleFormsCannotRecreateFeedbackAfterUndoOrUndoANewerDecision() {
        service.refresh();
        UUID id = local("Q980001");
        assertThatThrownBy(() -> service.undoFeedback(id, 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        service.dismiss("Q980001", 0L);
        assertThatThrownBy(() -> service.dismiss("Q980001", 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        service.undoFeedback(id, 1L);
        assertThatThrownBy(() -> service.dismiss("Q980001", 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        service.dismiss("Q980001", 2L);
        assertThatThrownBy(() -> service.undoFeedback(id, 1L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        ratings.save(id, "9,5", 3L);
        assertThatThrownBy(() -> service.undoFeedback(id, 3L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        service.undoFeedback(id, 4L);
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(95);
        assertThat(ratings.rating(id).version()).isEqualTo(5);
    }

    @Test void failedFeedbackRollsBackItsNewMovieIdentityAndFeedbackAndInvalidInputWritesNothing() {
        service.refresh();
        long before = jdbc.queryForObject("SELECT count(*) FROM movie", Long.class);
        assertThatThrownBy(() -> service.dismiss("Q980001", 9L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        assertThat(catalog.localId("Q980001")).isEmpty();
        assertThatThrownBy(() -> service.dismiss("Q980999", 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(404));
        assertThatThrownBy(() -> service.undoFeedback(UUID.randomUUID(), 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(404));
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new HistoryProblem(503, "Falha fictícia após gravar feedback.");
        }).when(repository).saveFeedback(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong());
        assertThatThrownBy(() -> service.dismiss("Q980001", 0L)).isInstanceOf(HistoryProblem.class);
        assertThat(catalog.localId("Q980001")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isEqualTo(before);
        assertThat(service.feedback(0).items()).isEmpty();
        assertThat(ids()).hasSize(5);
    }

    @Test void concurrentDismissalsCreateOneIdentityAndConcurrentUndoHasOnlyOneWinner() throws Exception {
        service.refresh();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var actions = java.util.stream.IntStream.range(0, 2).mapToObj(i -> executor.submit(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                try { service.dismiss("Q980001", 0L); return 303; }
                catch (HistoryProblem problem) { return problem.status(); }
            })).toList();
            start.countDown();
            var results = new ArrayList<Integer>();
            for (var action : actions) results.add(action.get(10, TimeUnit.SECONDS));
            UUID id = catalog.localId("Q980001").orElseThrow();
            movies.add(id);
            assertThat(results).containsExactlyInAnyOrder(303, 409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie_external_identity WHERE external_id = 'Q980001'", Long.class)).isOne();
            var undoStart = new CountDownLatch(1);
            var undos = java.util.stream.IntStream.range(0, 2).mapToObj(i -> executor.submit(() -> {
                assertThat(undoStart.await(10, TimeUnit.SECONDS)).isTrue();
                try { service.undoFeedback(id, 1L); return 303; }
                catch (HistoryProblem problem) { return problem.status(); }
            })).toList();
            undoStart.countDown();
            results.clear();
            for (var action : undos) results.add(action.get(10, TimeUnit.SECONDS));
            assertThat(results).containsExactlyInAnyOrder(303, 409);
            assertThat(ratings.rating(id).version()).isEqualTo(2);
            assertThat(ids()).contains("Q980001");
        }
    }

    @Test void feedbackIsPaginatedAndRemainsUndoableAfterTheMovieLeavesThePool() throws Exception {
        service.refresh();
        for (int n = 980100; n < 980126; n++) {
            features(n, new Named("Q900010", "Fictício"));
            service.dismiss("Q" + n, 0L);
            movies.add(catalog.localId("Q" + n).orElseThrow());
        }
        var first = service.feedback(0);
        var second = service.feedback(1);
        assertThat(first.total()).isEqualTo(26);
        assertThat(first.items()).hasSize(25);
        assertThat(first.hasNext()).isTrue();
        assertThat(second.items()).hasSize(1).doesNotContainAnyElementsOf(first.items());
        assertThat(second.hasNext()).isFalse();
        assertThat(service.feedback(2).items()).isEmpty();
        mvc.perform(get("/api/frontend/recommendations/feedback?page=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(1))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/frontend/recommendations/feedback?page=-1")).andExpect(status().isBadRequest());
        var entry = second.items().getFirst();
        service.undoFeedback(entry.movieId(), entry.version());
        assertThat(service.feedback(0).total()).isEqualTo(25);
        assertThat(ids()).hasSize(5);
        assertThat(client.requests).isOne();
    }

    @Test void realHttpFeedbackFormsPersistAndUndoWithCsrfAndWithoutRemoteCalls() throws Exception {
        service.refresh();
        try (var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5)).build()) {
            String base = "http://127.0.0.1:" + port;
            var page = http.send(HttpRequest.newBuilder(URI.create(base + "/api/frontend/recommendations/feedback")).build(), HttpResponse.BodyHandlers.ofString());
            String token = HttpContract.csrf(page.body());
            var mark = HttpRequest.newBuilder(URI.create(base + "/api/frontend/recommendations/Q980001/feedback"))
                    .header("Content-Type", "application/x-www-form-urlencoded");
            assertThat(http.send(mark.POST(HttpRequest.BodyPublishers.ofString("version=0")).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
            assertThat(http.send(mark.POST(HttpRequest.BodyPublishers.ofString("version=0&_csrf=" + token)).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            UUID id = catalog.localId("Q980001").orElseThrow();
            movies.add(id);
            assertThat(ids()).doesNotContain("Q980001");
            var blocked = http.send(HttpRequest.newBuilder(URI.create(base + "/api/frontend/recommendations/feedback")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(blocked.statusCode()).isEqualTo(200);
            String undoToken = HttpContract.csrf(blocked.body());
            assertThat(blocked.body()).contains("\"version\":\"1\"");
            var undo = HttpRequest.newBuilder(URI.create(base + "/api/frontend/movies/" + id + "/feedback/delete"))
                    .header("Content-Type", "application/x-www-form-urlencoded");
            assertThat(http.send(undo.POST(HttpRequest.BodyPublishers.ofString("version=1")).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
            var result = http.send(undo.POST(HttpRequest.BodyPublishers.ofString("version=1&_csrf=" + undoToken)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(result.body()).contains("\"saved\":true");
            assertThat(ids()).contains("Q980001");
            assertThat(history.summary(id).total()).isZero();
            assertThat(ratings.rating(id).scoreTenths()).isNull();
            assertThat(client.requests).isOne();
        }
    }

    @Test void ranksTheSameEligiblePoolAndUsesCommittedRatingAndMetadataChangesWithoutHttp() throws Exception {
        service.refresh();
        var science = new Named("Q900010", "Ficção científica");
        var drama = new Named("Q900011", "Drama");
        features(980005, science);
        features(980010, science);
        UUID source = local("Q980010");
        viewing(source, Completion.UNKNOWN);
        ratings.save(source, "9,5", 0L);
        var before = jdbc.queryForMap("SELECT (SELECT count(*) FROM movie) AS movies, (SELECT count(*) FROM viewing_event) AS viewings, (SELECT count(*) FROM personal_rating) AS ratings");
        var ranking = service.recommendations();
        assertThat(ranking.mode()).isEqualTo(CandidateData.Mode.PERSONALIZED);
        assertThat(ranking.items().getFirst().candidate().snapshot().film().id()).isEqualTo("Q980005");
        assertThat(ranking.items().getFirst().reasons()).singleElement().satisfies(reason -> {
            assertThat(reason.movieId()).isEqualTo(source);
            assertThat(reason.scoreTenths()).isEqualTo(95);
            assertThat(reason.viewings()).isOne();
        });
        assertThat(ranking.items()).extracting(s -> s.candidate()).containsExactlyInAnyOrderElementsOf(service.pool().items());
        assertThat(jdbc.queryForMap("SELECT (SELECT count(*) FROM movie) AS movies, (SELECT count(*) FROM viewing_event) AS viewings, (SELECT count(*) FROM personal_rating) AS ratings")).isEqualTo(before);
        mvc.perform(get("/api/frontend/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Ficção científica")));
        ratings.save(source, "0", ratings.rating(source).version());
        assertThat(service.recommendations().items().getLast().score()).isNegative();
        ratings.delete(source, ratings.rating(source).version());
        assertThat(service.recommendations().items().getFirst().score()).isPositive();
        features(980010, drama);
        assertThat(service.recommendations().mode()).isEqualTo(CandidateData.Mode.GENERAL);
        assertThat(client.requests).isOne();
    }

    @Test void isolatedRatingMovesToRewatchWithoutFabricatingAViewing() {
        service.refresh();
        features(980005, new Named("Q900010", "Ficção científica"));
        UUID rated = local("Q980005");
        ratings.save(rated, "10", 0L);
        assertThat(service.recommendations().items()).noneMatch(item -> rated.equals(item.candidate().localId()));
        var result = service.rewatchRecommendations();
        assertThat(result.items().getFirst().candidate().localId()).isEqualTo(rated);
        assertThat(result.items().getFirst().score()).isEqualTo(0.65 * (1.0 / 1.5));
        assertThat(result.items().getFirst().reasons()).singleElement().satisfies(reason -> assertThat(reason.viewings()).isZero());
        assertThat(repository.evidence()).singleElement().satisfies(item -> assertThat(item.dates()).isEmpty());
        assertThat(history.summary(rated).total()).isZero();
        ratings.delete(rated, ratings.rating(rated).version());
        assertThat(service.recommendations().mode()).isEqualTo(CandidateData.Mode.GENERAL);
    }

    @Test void deletionAndFeedbackAffectTheNextRankingWithoutContaminatingTheProfile() {
        service.refresh();
        var genre = new Named("Q900010", "Ficção científica");
        features(980005, genre);
        features(980010, genre);
        UUID source = local("Q980010"), candidate = local("Q980005");
        UUID event = viewing(source, Completion.INCOMPLETE);
        var positive = service.recommendations().items().getFirst();
        assertThat(positive.score()).isPositive();
        jdbc.update("INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES (?, 'NOT_INTERESTED', 0)", candidate);
        assertThat(service.recommendations().items()).noneMatch(s -> s.candidate().localId() != null && s.candidate().localId().equals(candidate));
        jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", candidate);
        assertThat(service.recommendations().items().getFirst()).isEqualTo(positive);
        history.delete(event, 0L, true);
        assertThat(service.recommendations().mode()).isEqualTo(CandidateData.Mode.GENERAL);
        assertThat(history.summary(candidate).total()).isZero();
        assertThat(ratings.rating(candidate).scoreTenths()).isNull();
        assertThat(client.requests).isOne();
    }

    @Test void profileAndExclusionsShareAReadOnlyRepeatableReadSnapshotDuringConcurrentCommit() throws Exception {
        service.refresh();
        var genre = new Named("Q900010", "Ficção científica");
        features(980005, genre);
        features(980010, genre);
        UUID source = local("Q980010");
        ratings.save(source, "0", 0L);
        try (var executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                executor.submit(() -> {
                    ratings.save(source, "10", ratings.rating(source).version());
                    viewing(local("Q980005"), Completion.UNKNOWN);
                }).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).doCallRealMethod().when(repository).evidence();
            var before = service.recommendations();
            assertThat(before.items().getLast().candidate().snapshot().film().id()).isEqualTo("Q980005");
            assertThat(before.items().getLast().score()).isNegative();
            var after = service.recommendations();
            assertThat(after.items()).noneMatch(s -> s.candidate().snapshot().film().id().equals("Q980005"));
            assertThat(repository.evidence()).filteredOn(item -> item.movieId().equals(source))
                    .singleElement().satisfies(item -> assertThat(item.scoreTenths()).isEqualTo(100));
        }
    }

    @Test void committedMovieCorrectionAndDateEditChangeTheNextProfile() {
        service.refresh();
        var science = new Named("Q900010", "Ficção científica");
        var drama = new Named("Q900011", "Drama");
        features(980005, science);
        features(980004, drama);
        features(980010, science);
        features(980011, drama);
        UUID first = local("Q980010"), second = local("Q980011");
        UUID event = viewing(first, Completion.UNKNOWN);
        var initial = service.recommendations().items().getFirst();
        assertThat(initial.candidate().snapshot().film().id()).isEqualTo("Q980005");
        var previous = history.viewing(event);
        history.edit(event, new ViewingForm(first, previous.commandId(), previous.version(), LocalDate.of(2026, 12, 2),
                null, null, null, Precision.DATE, null, Completion.UNKNOWN, false));
        assertThat(service.recommendations().items().getFirst().score()).isGreaterThan(initial.score());
        jdbc.update("UPDATE viewing_event SET movie_id = ? WHERE id = ?", second, event);
        var next = service.recommendations();
        assertThat(next.items().getFirst().candidate().snapshot().film().id()).isEqualTo("Q980004");
        assertThat(next.items().getFirst().reasons()).singleElement().satisfies(reason -> assertThat(reason.movieId()).isEqualTo(second));
        assertThat(repository.evidence()).singleElement().satisfies(item -> assertThat(item.dates()).containsExactly(LocalDate.of(2026, 12, 2)));
        assertThat(client.requests).isOne();
    }

    @Test void independentDiscoveryPersistsWithoutCreatingPersonalDataAndGetDoesNotCallHttp() throws Exception {
        var before = jdbc.queryForMap("SELECT (SELECT count(*) FROM movie) AS movies, (SELECT count(*) FROM viewing_event) AS viewings, (SELECT count(*) FROM personal_rating) AS ratings");
        assertThat(service.pool().refresh()).isNull();
        service.refresh();
        assertThat(ids()).containsExactly("Q980001", "Q980002", "Q980003", "Q980004", "Q980005");
        assertThat(service.pool().total()).isEqualTo(5);
        assertThat(service.pool().refresh().succeededAt()).isNotNull();
        assertThat(service.pool().items()).allSatisfy(item -> assertThat(item.localId()).isNull());
        assertThat(jdbc.queryForMap("SELECT (SELECT count(*) FROM movie) AS movies, (SELECT count(*) FROM viewing_event) AS viewings, (SELECT count(*) FROM personal_rating) AS ratings")).isEqualTo(before);
        int requests = client.requests;
        mvc.perform(get("/api/frontend/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Homônimo fictício")))
                .andExpect(content().string(containsString("\"eligible\":5")));
        assertThat(client.requests).isEqualTo(requests);
    }

    @Test void excludesEveryViewingAndRatingButPreservesUnmappedHomonyms() {
        service.refresh();
        UUID watched = local("Q980001");
        viewing(watched, Completion.UNKNOWN);
        UUID incomplete = local("Q980002");
        UUID imported = viewing(incomplete, Completion.INCOMPLETE);
        jdbc.update("UPDATE viewing_event SET origin = 'IMPORTED' WHERE id = ?", imported);
        UUID completed = local("Q980003");
        viewing(completed, Completion.COMPLETED);
        UUID rated = local("Q980004");
        ratings.save(rated, "0", 0L);
        viewing(local(null), Completion.UNKNOWN);
        assertThat(ids()).containsExactly("Q980005");
        assertThat(ratings.rating(rated).scoreTenths()).isZero();
    }

    @Test void feedbackExclusionAndRemovalOnlyAffectMappedMovieAndLeaveRatingsAndHistoryAlone() {
        service.refresh();
        UUID id = local("Q980001");
        ratings.save(id, "9,5", 0L);
        jdbc.update("INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES (?, 'NOT_INTERESTED', 0)", id);
        assertThat(ids()).doesNotContain("Q980001").contains("Q980002");
        assertThat(history.summary(id).total()).isZero();
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(95);
        jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", id);
        assertThat(ids()).doesNotContain("Q980001");
        assertThat(service.rewatchRecommendations().items()).anyMatch(s -> s.candidate().snapshot().film().id().equals("Q980001"));
    }

    @Test void committedDeletionAndCorrectionAreAppliedOnTheNextReadWithoutAnotherRefresh() {
        service.refresh();
        UUID first = local("Q980001"), second = local("Q980002");
        UUID event = viewing(first, Completion.UNKNOWN);
        assertThat(ids()).doesNotContain("Q980001").contains("Q980002");
        jdbc.update("UPDATE viewing_event SET movie_id = ? WHERE id = ?", second, event);
        assertThat(ids()).contains("Q980001").doesNotContain("Q980002");
        history.delete(event, 0L, true);
        assertThat(ids()).contains("Q980001", "Q980002");
        assertThat(client.requests).isOne();
    }

    @Test void unresolvedImportIsReportedWithoutPretendingThatATitleProvesAViewing() throws Exception {
        service.refresh();
        imports.upload("NETFLIX", NetflixCsvParser.FORMAT, scope, true,
                new MockMultipartFile("file", "fictional.csv", "text/csv", "Title,Date\nHomônimo fictício,12/1/26\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(service.pool().unresolved()).isOne();
        assertThat(ids()).hasSize(5);
        mvc.perform(get("/api/frontend/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("\"unresolved\":1")));
    }

    @Test void failedSecondPageRetainsCommittedPagesAndEmptyRunDoesNotEraseThePool() throws Exception {
        service.refresh();
        var old = service.pool();
        var cache = catalog.snapshot("Q980001");
        allowRefresh();
        client.pages = List.of(List.of(film(980006)), List.of(film(980007)));
        client.failurePage = 1;
        service.refresh("ALL", true);
        assertThat(service.pool().items()).hasSize(old.items().size() + 1);
        assertThat(catalog.snapshot("Q980001")).isEqualTo(cache);
        assertThat(catalog.snapshot("Q980006")).isPresent();
        assertThat(service.pool().refresh().errorCode()).isEqualTo("SOURCE_UNAVAILABLE");
        mvc.perform(get("/api/frontend/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("\"failed\":true")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("SECRET"))));
        allowRefresh();
        client.failurePage = -1;
        client.pages = List.of(List.of());
        service.refresh("ALL", true);
        assertThat(service.pool().items()).hasSize(old.items().size() + 1);
        assertThat(service.pool().refresh().errorCode()).isNull();
        assertThat(service.pool().refresh().succeededAt()).isNotNull();
        assertThat(catalog.snapshot("Q980001")).isEqualTo(cache);
    }

    @Test void cacheAndMembershipReplacementRollBackTogetherOnDatabaseFailure() {
        service.refresh();
        var old = service.pool();
        var cache = catalog.snapshot("Q980001");
        var changed = new Film("Q980001", "Novo título fictício", null, null, null, null, List.of(), List.of(), 2, new ProductionCountries(List.of("Q155"), true));
        var invalid = new Film("invalid-id", "Inválido", null, null, null, null, List.of(), List.of(), 1, new ProductionCountries(List.of("Q155"), true));
        assertThatThrownBy(() -> repository.replace(List.of(changed, invalid), Instant.now().plusSeconds(1)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(service.pool().items()).isEqualTo(old.items());
        assertThat(service.pool().refresh()).isEqualTo(old.refresh());
        assertThat(catalog.snapshot("Q980001")).isEqualTo(cache);
    }

    @Test void firstFailureHasNoSuccessTimestampAndDoesNotFabricateCandidates() {
        client.failurePage = 0;
        service.refresh();
        assertThat(service.pool().total()).isZero();
        assertThat(service.pool().refresh().succeededAt()).isNull();
        assertThat(service.pool().refresh().errorCode()).isEqualTo("SOURCE_UNAVAILABLE");
    }

    @Test void ingestionResumesAfterOneHundredAndReplaysWithoutDuplicatesOrActivity() {
        client.pages = java.util.stream.IntStream.range(0, 8).mapToObj(page -> java.util.stream.IntStream.range(0, 20)
                .mapToObj(i -> film(980100 + page * 20 + i)).toList()).toList();
        service.refresh();
        var first = ingestion.recent().getFirst();
        assertThat(first.pages()).isEqualTo(5);
        assertThat(first.nextOffset()).isEqualTo(100);
        assertThat(first.state()).isEqualTo("PARTIAL");
        assertThat(service.pool().total()).isEqualTo(100);
        allowRefresh();
        service.refresh();
        var finished = ingestion.find(first.id());
        assertThat(finished.state()).isEqualTo("COMPLETE");
        assertThat(finished.verified()).isEqualTo(160);
        assertThat(finished.added()).isEqualTo(160);
        assertThat(service.pool().total()).isEqualTo(160);
        allowRefresh(); service.refresh();
        assertThat(client.requests).isEqualTo(8);
        service.refresh("ALL", true);
        assertThat(service.pool().total()).isEqualTo(160);
        assertThat(ingestion.recent().getFirst().added()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie_external_identity WHERE external_id BETWEEN 'Q980100' AND 'Q980259'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event v JOIN movie_external_identity e ON e.movie_id = v.movie_id WHERE e.external_id BETWEEN 'Q980100' AND 'Q980259'", Integer.class)).isZero();
    }

    @Test void ingestionKeepsPendingAndBlockedCountsAndReconcilesOnlyByVerifiedIdentity() {
        var india = new Film("Q980003", "Fictício", null, 2026, null, null, List.of(), List.of(), 1,
                new ProductionCountries(List.of("Q155", "Q668"), true));
        var missing = new Film("Q980004", "Fictício", null, null, null, null, List.of(), List.of(), 1,
                new ProductionCountries(List.of("Q155"), true));
        var old = new Film("Q980005", "Fictício", null, 1984, null, null, List.of(), List.of(), 1,
                new ProductionCountries(List.of("Q155"), true));
        client.pages = List.of(List.of(film(980001), film(980001), india, missing, old));
        service.refresh();
        var run = ingestion.recent().getFirst();
        assertThat(run.received()).isEqualTo(5);
        assertThat(run.uniqueReceived()).isEqualTo(4);
        assertThat(run.blockedCountry()).isOne();
        assertThat(run.blockedYear()).isOne();
        assertThat(run.pendingYear()).isOne();
        assertThat(run.added()).isOne();
        assertThat(ids()).containsExactly("Q980001");
        assertThat(ingestion.coverage().metadata()).isGreaterThanOrEqualTo(4);
    }

    @Test void pageTransactionRollsBackMetadataMembershipAndCursorTogether() {
        var now = Instant.now();
        var run = ingestion.begin("ALL", false, now);
        var invalid = new Film("invalid-id", "Fictício", null, 2026, null, null, List.of(), List.of(), 1,
                new ProductionCountries(List.of("Q155"), true));
        assertThatThrownBy(() -> ingestion.commitPage(run, new WikidataClient.DiscoveryPage(
                List.of("Q980001", "invalid-id"), List.of(film(980001), invalid), 20), now)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(ingestion.find(run.id()).pages()).isZero();
        assertThat(catalog.snapshot("Q980001")).isEmpty();
        assertThat(service.pool().total()).isZero();
        assertThatThrownBy(() -> ingestion.begin("ALL", false, now.plusSeconds(61))).isInstanceOf(HistoryProblem.class);
        ingestion.release(run.id());
        ingestion.fail(run.id(), now.plusSeconds(3600), now);
        assertThatThrownBy(() -> ingestion.begin("Q157443", true, now.plusSeconds(120))).isInstanceOf(HistoryProblem.class);
    }

    @Test void brImporterEnrichesExistingIdentityAddsEligibleCandidatesAndPreservesThePersonalTitle() {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
        var film = film(980001);
        var first = CatalogBulkImport.importCandidate(new CatalogRepository(jdbc), jdbc, transaction, film);
        movies.add(first.movieId());
        jdbc.update("UPDATE movie SET user_title = 'Meu título fictício' WHERE id = ?", first.movieId());
        var repeat = CatalogBulkImport.importCandidate(new CatalogRepository(jdbc), jdbc, transaction, film);
        assertThat(first.added()).isTrue(); assertThat(repeat.added()).isFalse();
        assertThat(repeat.movieId()).isEqualTo(first.movieId());
        assertThat(history.movie(first.movieId()).title()).isEqualTo("Meu título fictício");
        assertThat(service.pool().total()).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event WHERE movie_id = ?", Integer.class, first.movieId())).isZero();
    }

    @Test void realHttpCommandRequiresCsrfAndReturnsThePersistedLocalResult() throws Exception {
        try (var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5)).build()) {
            String base = "http://127.0.0.1:" + port;
            var page = http.send(HttpRequest.newBuilder(URI.create(base + "/api/frontend/catalog/update")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200);
            String token = HttpContract.csrf(page.body());
            var form = HttpRequest.newBuilder(URI.create(base + "/api/frontend/catalog/update"))
                    .header("Content-Type", "application/x-www-form-urlencoded");
            assertThat(http.send(form.POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
            var response = http.send(form.POST(HttpRequest.BodyPublishers.ofString("_csrf=" + token)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"total\":5");
            assertThat(ids()).hasSize(5);
        }
    }

    @Test void upgradeV16PreservesExistingTablesAndStartsWithoutFabricatedProgress() {
        String schema = "ingestion_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url"), user = env.getRequiredProperty("spring.datasource.username"), password = env.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("15").load().migrate();
            jdbc.update("INSERT INTO " + schema + ".movie(id,user_title) VALUES (?, 'Anterior fictício')", UUID.randomUUID());
            var tables = jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = ? AND tablename != 'flyway_schema_history' ORDER BY tablename", String.class, schema);
            var before = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList();
            var upgrade = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(upgrade.migrate().migrationsExecuted).isZero();
            assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".catalog_ingestion_run", Integer.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    @Test void upgradeV6PreservesPersonalDataAndProvenanceAndStartsWithNoFabricatedPool() {
        String schema = "candidate_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url"), user = env.getRequiredProperty("spring.datasource.username"), password = env.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("6").load().migrate();
            UUID movie = UUID.randomUUID(), event = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id,user_title) VALUES (?, 'Anterior fictício')", movie);
            jdbc.update("INSERT INTO " + schema + ".personal_rating(movie_id,score_tenths,version) VALUES (?,0,0)", movie);
            jdbc.update("INSERT INTO " + schema + ".viewing_event(id,movie_id,observed_date,time_precision,completion,origin) VALUES (?,?,'2026-12-01','DATE','UNKNOWN','IMPORTED')", event, movie);
            jdbc.update("INSERT INTO " + schema + ".import_scope VALUES ('NETFLIX','anterior')");
            jdbc.update("INSERT INTO " + schema + ".source_record(id,source,source_scope,source_fingerprint,viewing_event_id) VALUES (?,'NETFLIX','anterior',repeat('a',64),?)", UUID.randomUUID(), event);
            var tables = List.of("movie", "personal_rating", "viewing_event", "source_record", "import_scope");
            var before = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList();
            var current = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("7").load();
            assertThat(current.migrate().migrationsExecuted).isOne();
            assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".candidate_pool", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".candidate_refresh", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".recommendation_feedback", Integer.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
}

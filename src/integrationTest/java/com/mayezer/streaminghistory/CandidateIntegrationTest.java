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
    @Value("${local.server.port}") int port;
    final List<UUID> movies = new ArrayList<>();
    final String scope = "candidates-" + UUID.randomUUID();

    static Film film(int n) { return new Film("Q" + n, "Homônimo fictício", null, 2026, null, null, List.of(), List.of(), 1); }

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean @Primary Stub candidateClient() { return new Stub(); }
    }
    static class Stub extends WikidataClient {
        List<List<Film>> pages;
        int failurePage;
        int requests;
        @Override public Search discover(int page) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            requests++;
            if (page == failurePage) throw new HistoryProblem(503, "SECRET-UPSTREAM-DATA");
            return new Search(pages.get(page), page + 1 < pages.size());
        }
    }

    @BeforeEach void setup() {
        client.pages = List.of(List.of(film(980001), film(980002), film(980003), film(980004), film(980005)));
        client.failurePage = -1;
        client.requests = 0;
        jdbc.update("DELETE FROM candidate_pool");
        jdbc.update("DELETE FROM candidate_refresh");
    }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM candidate_pool");
        jdbc.update("DELETE FROM candidate_refresh");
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
    void allowRefresh() { jdbc.update("UPDATE candidate_refresh SET attempted_at = attempted_at - interval '2 minutes', succeeded_at = succeeded_at - interval '2 minutes'"); }

    void features(int n, Named genre) {
        var film = new Film("Q" + n, "Fictício " + n, null, 2026, null, null, List.of(genre), List.of(), 2);
        Instant now = Instant.now();
        catalog.save(new Snapshot(film, now, now.plusSeconds(86400)));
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
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Compartilha gênero: Ficção científica")));
        ratings.save(source, "0", ratings.rating(source).version());
        assertThat(service.recommendations().items().getLast().score()).isNegative();
        ratings.delete(source, ratings.rating(source).version());
        assertThat(service.recommendations().items().getFirst().score()).isPositive();
        features(980010, drama);
        assertThat(service.recommendations().mode()).isEqualTo(CandidateData.Mode.GENERAL);
        assertThat(client.requests).isOne();
    }

    @Test void isolatedRatingIsProfileEvidenceAndDoesNotExcludeTheCandidate() {
        service.refresh();
        features(980005, new Named("Q900010", "Ficção científica"));
        UUID rated = local("Q980005");
        ratings.save(rated, "10", 0L);
        var result = service.recommendations();
        assertThat(result.items().getFirst().candidate().localId()).isEqualTo(rated);
        assertThat(result.items().getFirst().score()).isEqualTo(0.6);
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
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Homônimo fictício")))
                .andExpect(content().string(containsString("5 candidatos após exclusões")));
        assertThat(client.requests).isEqualTo(requests);
    }

    @Test void excludesEveryViewingCompletionAndImportedIdentityButNotRatingOnlyOrHomonym() {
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
        assertThat(ids()).containsExactly("Q980004", "Q980005");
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
        assertThat(ids()).contains("Q980001");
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
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 itens de importação")));
    }

    @Test void failedSecondPagePreservesCacheAndPoolAndSuccessfulEmptyRefreshIsDistinct() throws Exception {
        service.refresh();
        var old = service.pool();
        var cache = catalog.snapshot("Q980001");
        allowRefresh();
        client.pages = List.of(List.of(film(980006)), List.of(film(980007)));
        client.failurePage = 1;
        service.refresh();
        assertThat(service.pool().items()).isEqualTo(old.items());
        assertThat(catalog.snapshot("Q980001")).isEqualTo(cache);
        assertThat(catalog.snapshot("Q980006")).isEmpty();
        assertThat(service.pool().refresh().errorCode()).isEqualTo("SOURCE_UNAVAILABLE");
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Fonte indisponível")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("SECRET"))));
        allowRefresh();
        client.failurePage = -1;
        client.pages = List.of(List.of());
        service.refresh();
        assertThat(service.pool().items()).isEmpty();
        assertThat(service.pool().refresh().errorCode()).isNull();
        assertThat(service.pool().refresh().succeededAt()).isNotNull();
        assertThat(catalog.snapshot("Q980001")).isEqualTo(cache);
    }

    @Test void cacheAndMembershipReplacementRollBackTogetherOnDatabaseFailure() {
        service.refresh();
        var old = service.pool();
        var cache = catalog.snapshot("Q980001");
        var changed = new Film("Q980001", "Novo título fictício", null, null, null, null, List.of(), List.of(), 2);
        var invalid = new Film("invalid-id", "Inválido", null, null, null, null, List.of(), List.of(), 1);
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

    @Test void realHttpFormRequiresCsrfAndRedirectsToThePersistedLocalResult() throws Exception {
        try (var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5)).build()) {
            String base = "http://127.0.0.1:" + port;
            var page = http.send(HttpRequest.newBuilder(URI.create(base + "/recommendations")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200);
            var token = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(page.body());
            assertThat(token.find()).isTrue();
            var form = HttpRequest.newBuilder(URI.create(base + "/recommendations/refresh"))
                    .header("Content-Type", "application/x-www-form-urlencoded");
            assertThat(http.send(form.POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
            var response = http.send(form.POST(HttpRequest.BodyPublishers.ofString("_csrf=" + token.group(1))).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(303);
            assertThat(response.headers().firstValue("Location")).contains("/recommendations");
            assertThat(ids()).hasSize(5);
        }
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
            var current = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(current.migrate().migrationsExecuted).isOne();
            assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".candidate_pool", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".candidate_refresh", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".recommendation_feedback", Integer.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
}

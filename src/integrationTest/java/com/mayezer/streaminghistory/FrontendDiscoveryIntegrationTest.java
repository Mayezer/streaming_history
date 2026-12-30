package com.mayezer.streaminghistory;

import java.net.URI;
import java.net.http.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.mayezer.streaminghistory.frontend.FrontendDiscoveryService;
import com.mayezer.streaminghistory.frontend.FrontendRecommendations;
import com.mayezer.streaminghistory.availability.*;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.*;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;
import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class FrontendDiscoveryIntegrationTest {
    @Autowired FrontendDiscoveryService frontend;
    @MockitoSpyBean CandidateService candidates;
    @Autowired CandidateRepository repository;
    @Autowired CatalogRepository catalog;
    @Autowired AvailabilityRepository availability;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean WikidataClient wikidata;
    @MockitoBean StreamingAvailabilityClient source;
    @Value("${local.server.port}") int port;
    static final Instant OLD = Instant.parse("2025-01-01T00:00:00Z");
    static final List<String> TABLES = List.of("movie", "movie_external_identity", "viewing_event", "viewing_command",
            "personal_rating", "recommendation_feedback", "recommendation_interest", "recommendation_model",
            "recommendation_learning", "catalog_metadata", "candidate_pool", "candidate_refresh", "watch_availability");

    @BeforeEach void setup() {
        reset(candidates, wikidata, source);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        clear();
    }
    @AfterEach void clear() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        reset(candidates);
        jdbc.execute("TRUNCATE movie, catalog_metadata, candidate_refresh, recommendation_model CASCADE");
        jdbc.update("UPDATE recommendation_learning SET enabled = false WHERE singleton");
    }
    Film film(int i, boolean features) {
        return film(i, features, 1985);
    }
    Film film(int i, boolean features, Integer year) {
        return new Film("Q999778" + i, "Homônimo fictício", null, year, null, null,
                features ? List.of(new Named("Q123", "Gênero fictício")) : List.of(), List.of(), i, new ProductionCountries(List.of("Q155"), true));
    }
    UUID local(Film film, String score, boolean viewing) {
        UUID id = catalog.associate(film.id(), null);
        if (score != null) ratings.save(id, score, 0L);
        if (viewing) history.add(new ViewingForm(id, UUID.randomUUID(), 0L, null, null, null, null,
                Precision.UNKNOWN, null, Completion.INCOMPLETE, true));
        return id;
    }
    List<String> rows() {
        return TABLES.stream().map(table -> jdbc.queryForObject(
                "SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text), '[]')::text FROM " + table + " t", String.class)).toList();
    }
    void parity(boolean rewatch, int page) {
        var expected = rewatch ? candidates.rewatchRecommendations() : candidates.recommendations();
        var selected = expected.items().stream().skip((long) page * 25).limit(25).toList();
        var result = frontend.recommendations(rewatch, page);
        assertThat(result.items()).extracting(FrontendRecommendations.Item::id)
                .containsExactlyElementsOf(selected.stream().map(s -> s.candidate().snapshot().film().id()).toList());
        assertThat(result.items()).extracting(FrontendRecommendations.Item::score)
                .containsExactlyElementsOf(selected.stream().map(CandidateData.Suggestion::score).toList());
        assertThat(result.items()).extracting(FrontendRecommendations.Item::ratingLabel)
                .containsExactlyElementsOf(selected.stream().map(s -> s.candidate().ratingLabel()).toList());
        assertThat(result.mode()).isEqualTo(expected.mode().name());
        assertThat(result.strategy()).isEqualTo(expected.strategy());
        assertThat(result.total()).isEqualTo(expected.items().size());
    }

    @Test void discoveryMatchesJavaExclusionsIdentitiesZeroIncompleteActivityAndInterestWithNoWritesOrHttp() {
        var films = IntStream.rangeClosed(1, 6).mapToObj(i -> film(i, false)).toList();
        repository.replace(films, Instant.now());
        local(films.get(0), "0", false);
        local(films.get(1), null, true);
        candidates.dismiss(films.get(2).id(), 0L);
        repository.saveInterest(films.get(3).id(), "content-v3", 0);
        var before = rows();
        parity(false, 0); parity(true, 0);
        var report = frontend.recommendations(false, 0);
        assertThat(report.mode()).isEqualTo("GENERAL");
        assertThat(report.items()).extracting(FrontendRecommendations.Item::id)
                .containsExactly(films.get(3).id(), films.get(4).id(), films.get(5).id());
        assertThat(report.items().getFirst().interested()).isTrue();
        assertThat(report.items()).allSatisfy(item -> assertThat(item.reasons()).isEmpty());
        assertThat(frontend.recommendations(true, 0).items()).extracting(FrontendRecommendations.Item::ratingLabel)
                .containsExactly("Deslike", "Sem avaliação");
        assertThat(report.pool().total()).isEqualTo(6); assertThat(report.pool().eligible()).isEqualTo(3);
        assertThat(rows()).isEqualTo(before);
        verifyNoInteractions(wikidata);
        verify(source, never()).lookup(any());
    }

    @Test void positiveAndInsufficientEvidenceAndChangedExclusionsAreRecomputedByJavaOnly() {
        var films = IntStream.rangeClosed(1, 3).mapToObj(i -> film(i, true)).toList();
        repository.replace(films, Instant.now());
        UUID rated = local(films.get(0), "10", true);
        var positive = frontend.recommendations(false, 0);
        parity(false, 0);
        assertThat(positive.mode()).isEqualTo("PERSONALIZED");
        assertThat(positive.items().getFirst().reasons()).singleElement().satisfies(reason -> {
            assertThat(reason.movieId()).isEqualTo(rated); assertThat(reason.ratingLabel()).isEqualTo("Amei");
        });
        ratings.save(rated, "0", ratings.rating(rated).version());
        assertThat(frontend.recommendations(false, 0).mode()).isEqualTo("INSUFFICIENT");
        assertThat(frontend.recommendations(false, 0).items()).allSatisfy(item -> assertThat(item.reasons()).isEmpty());
        ratings.delete(rated, ratings.rating(rated).version());
        var weak = frontend.recommendations(false, 0);
        assertThat(weak.items().getFirst().reasons().getFirst().rated()).isFalse();
        local(films.get(1), null, true);
        assertThat(frontend.recommendations(false, 0).items()).hasSize(1);
        candidates.dismiss(films.get(2).id(), 0L);
        assertThat(frontend.recommendations(false, 0).mode()).isEqualTo("EMPTY");
        parity(false, 0);
    }

    @Test void productionPolicyPrecedesRankingAndRemovesExcludedReasonsUntilVerifiedRefresh() {
        var films = IntStream.rangeClosed(1, 30).mapToObj(i -> film(i, true)).toList();
        repository.replace(films, Instant.now());
        jdbc.update("""
                UPDATE catalog_metadata SET document = jsonb_set(document, '{productionCountries,ids}', '["Q668"]')
                WHERE external_id = ?""", films.get(0).id());
        jdbc.update("""
                UPDATE catalog_metadata SET document = jsonb_set(document, '{productionCountries,ids}', '["Q155","Q668"]')
                WHERE external_id = ?""", films.get(1).id());
        jdbc.update("UPDATE catalog_metadata SET document = document - 'productionCountries' WHERE external_id = ?", films.get(2).id());
        jdbc.update("""
                UPDATE catalog_metadata SET document = jsonb_set(document, '{productionCountries,complete}', 'false')
                WHERE external_id = ?""", films.get(3).id());
        var first = frontend.recommendations(false, 0);
        assertThat(first.pool().countryExclusions()).isEqualTo(java.util.Map.of(
                RecommendationEligibility.EXCLUDED_PRODUCTION_COUNTRY, 2, RecommendationEligibility.MISSING_COUNTRY, 1,
                RecommendationEligibility.INCOMPLETE_COUNTRY, 1));
        assertThat(first.total()).isEqualTo(26);
        assertThat(first.items()).hasSize(25);
        assertThat(frontend.recommendations(false, 1).items()).hasSize(1);
        var blocked = films.subList(0, 4).stream().map(Film::id).toList();
        assertThat(candidates.comparison().strategies()).allSatisfy(s ->
                assertThat(s.items()).noneMatch(item -> blocked.contains(item.candidate().snapshot().film().id())));
        var local = films.subList(0, 4).stream().map(f -> local(f, "10", true)).toList();
        assertThat(frontend.recommendations(true, 0).pool().countryExclusions()).isEqualTo(first.pool().countryExclusions());
        assertThat(frontend.recommendations(true, 0).items()).isEmpty();
        assertThat(frontend.recommendations(false, 0).items()).allMatch(item -> item.reasons().isEmpty());
        var now = Instant.now().plusSeconds(1);
        catalog.save(new Snapshot(films.get(2), now, now.plusSeconds(3600)));
        assertThat(frontend.recommendations(true, 0).items()).extracting(FrontendRecommendations.Item::id)
                .containsExactly(films.get(2).id());
        assertThat(local).allSatisfy(id -> {
            assertThat(history.summary(id).total()).isOne();
            assertThat(ratings.rating(id).scoreTenths()).isEqualTo(100);
        });
        verifyNoInteractions(wikidata);
    }

    @Test void originalReleaseYearGatesBothListsBeforePagingAndSurvivesHistoryAndMetadataChanges() {
        var films = new java.util.ArrayList<>(List.of(film(1, true, 1984), film(2, false, null), film(3, false, 2000)));
        IntStream.rangeClosed(4, 29).forEach(i -> films.add(film(i, false)));
        repository.replace(films, Instant.now());
        var conflict = history.createMovie("Homônimo fictício", 1999);
        catalog.associate(films.get(2).id(), conflict);
        var before = rows();
        var first = frontend.recommendations(false, 0);
        assertThat(first.pool().total()).isEqualTo(29);
        assertThat(first.pool().minimumYear()).isEqualTo(1985);
        assertThat(first.pool().yearExclusions()).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                RecommendationEligibility.BEFORE_MIN_YEAR, 1, RecommendationEligibility.MISSING_YEAR, 1,
                RecommendationEligibility.CONFLICTING_METADATA, 1));
        assertThat(first.total()).isEqualTo(26);
        assertThat(first.items()).hasSize(25).allMatch(item -> item.metadata().year() == 1985);
        assertThat(frontend.recommendations(false, 1).items()).singleElement().satisfies(item ->
                assertThat(item.metadata().year()).isEqualTo(1985));
        assertThat(rows()).isEqualTo(before);

        UUID old = local(films.get(0), "10", true);
        local(films.get(1), null, true);
        ratings.save(conflict, "10", 0L);
        local(films.get(3), "0", true);
        var rewatch = frontend.recommendations(true, 0);
        assertThat(rewatch.items()).extracting(FrontendRecommendations.Item::id).containsExactly(films.get(3).id());
        assertThat(rewatch.pool().yearExclusions()).isEqualTo(first.pool().yearExclusions());
        assertThat(frontend.recommendations(false, 0).hasNext()).isFalse();
        var now = Instant.now().plusSeconds(1);
        catalog.save(new Snapshot(film(3, false, 1999), now, now.plusSeconds(3600)));
        assertThat(frontend.recommendations(true, 0).items()).extracting(FrontendRecommendations.Item::id)
                .containsExactly(films.get(2).id(), films.get(3).id());
        assertThat(history.summary(old).total()).isOne();
        assertThat(ratings.rating(old).scoreTenths()).isEqualTo(100);
        verifyNoInteractions(wikidata);
    }

    @Test void diversifiesTheEntireListBeforePaginationComparisonAndRewatch() {
        var films = IntStream.rangeClosed(10, 39).mapToObj(n -> {
            var base = film(n, true);
            var direction = n < 32 ? List.of(new Named("Q900", "Direção"), new Named("Q901", "Codireção"))
                    : List.<Named>of();
            return new Film(base.id(), base.title(), null, 2000, null, null, base.genres(), direction,
                    base.revision(), base.productionCountries());
        }).toList();
        repository.replace(films, Instant.now());
        var page = frontend.recommendations(false, 0);
        assertThat(page.diversity().maxPerDirector()).isEqualTo(2);
        assertThat(page.diversity().moved()).isEqualTo(8);
        assertThat(page.items().get(2).rawPosition()).isEqualTo(23);
        assertThat(page.items().get(10).rawPosition()).isEqualTo(3);
        assertThat(page.total()).isEqualTo(30);
        var rest = frontend.recommendations(false, 1);
        assertThat(rest.items()).hasSize(5).doesNotContainAnyElementsOf(page.items());
        assertThat(rest.diversity()).isEqualTo(page.diversity());
        assertThat(candidates.comparison().strategies()).allSatisfy(strategy ->
                assertThat(strategy.diversity()).isEqualTo(page.diversity()));
        for (var film : films.subList(0, 22)) local(film, "10", true);
        var rewatch = frontend.recommendations(true, 0);
        assertThat(rewatch.total()).isEqualTo(2);
        assertThat(rewatch.diversity().withheld()).isEqualTo(20);
        assertThat(rewatch.pool().eligible()).isEqualTo(22);
    }

    @Test void discoveryPagesPreserveTheFullRankingAfterExclusionsAndHandleChanges() {
        var films = IntStream.rangeClosed(1, 54).mapToObj(i -> film(i, i % 2 == 0)).toList();
        repository.replace(films, Instant.now());
        local(films.get(1), "10", false);
        local(films.get(2), null, true);
        candidates.dismiss(films.get(3).id(), 0L);
        var before = rows();
        var seen = new java.util.ArrayList<String>();
        for (int page = 0; page < 4; page++) {
            parity(false, page);
            var result = frontend.recommendations(false, page);
            assertThat(result.number()).isEqualTo(page);
            assertThat(result.total()).isEqualTo(51);
            assertThat(result.hasNext()).isEqualTo(page < 2);
            assertThat(result.items()).hasSize(page < 2 ? 25 : page == 2 ? 1 : 0);
            result.items().forEach(item -> seen.add(item.id()));
        }
        assertThat(seen).doesNotHaveDuplicates().doesNotContain(films.get(1).id(), films.get(2).id(), films.get(3).id());
        for (int page : List.of(-1, 1_000_001)) assertThatThrownBy(() -> frontend.recommendations(false, page))
                .isInstanceOfSatisfying(HistoryProblem.class, problem -> assertThat(problem.status()).isEqualTo(400));
        assertThat(rows()).isEqualTo(before);
        candidates.dismiss(seen.getFirst(), 0L);
        assertThat(frontend.recommendations(false, 1).hasNext()).isFalse();
        assertThat(frontend.recommendations(false, 2).items()).isEmpty();
        verifyNoInteractions(wikidata);
        verify(source, never()).lookup(any());
    }

    @Test void rewatchPaginationUsesExactJavaOrderIncludingTiesZeroMissingAndPastTheEnd() {
        var films = IntStream.rangeClosed(1, 27).mapToObj(i -> film(i, false)).toList();
        repository.replace(films, Instant.now());
        for (int i = 0; i < films.size(); i++) local(films.get(i), i == 26 ? null : i < 2 ? "0" : "10", i == 26);
        var before = rows();
        for (int page = 0; page <= 2; page++) {
            parity(true, page);
            var result = frontend.recommendations(true, page);
            assertThat(result.items()).hasSize(page == 0 ? 25 : page == 1 ? 2 : 0);
            assertThat(result.hasNext()).isEqualTo(page == 0);
            assertThat(result.number()).isEqualTo(page);
        }
        assertThat(frontend.recommendations(true, 1).items()).extracting(FrontendRecommendations.Item::ratingLabel)
                .containsExactly("Deslike", "Sem avaliação");
        for (int invalid : List.of(-1, 1_000_001)) assertThatThrownBy(() -> frontend.recommendations(true, invalid))
                .isInstanceOfSatisfying(HistoryProblem.class, problem -> assertThat(problem.status()).isEqualTo(400));
        assertThat(rows()).isEqualTo(before);
    }

    @Test void metadataAndRegionalCacheKeepDatesMissingIdentityEmptyOffersAndPreservedFailuresExplicit() {
        var films = IntStream.rangeClosed(1, 5).mapToObj(i -> film(i, false)).toList();
        repository.replace(films, OLD);
        // CatalogRepository correctly rejects snapshots older than the last successful fetch.
        // Backdate this disposable fixture directly instead of attempting a rejected replacement.
        jdbc.update("UPDATE catalog_metadata SET fetched_at = ?, expires_at = ? WHERE external_id LIKE 'Q999778%'",
                java.sql.Timestamp.from(OLD), java.sql.Timestamp.from(OLD.plusSeconds(1)));
        jdbc.update("UPDATE candidate_refresh SET succeeded_at = ?", java.sql.Timestamp.from(OLD));
        repository.failed(Instant.now());
        availability.save(films.get(1).id(), new Entry(new Result(null, List.of()), OLD, OLD.plusSeconds(1), OLD, null));
        Instant now = Instant.now();
        availability.save(films.get(2).id(), new Entry(new Result("tt1234567", List.of()), now, now.plusSeconds(3600), now, null));
        availability.save(films.get(3).id(), new Entry(new Result("tt1234567", List.of(
                new Offer("Serviço fictício", Modality.ADDON, "Canal fictício", null, null))), OLD, OLD.plusSeconds(1), OLD, null));
        availability.save(films.get(3).id(), new Entry(null, null, null, now, "SOURCE_UNAVAILABLE"));
        availability.save(films.get(4).id(), new Entry(null, null, null, now, "SOURCE_UNAVAILABLE"));
        var before = rows();
        var report = frontend.recommendations(false, 0);
        assertThat(report.items()).allSatisfy(item -> {
            assertThat(item.metadata().stale()).isTrue(); assertThat(item.metadata().fetchedAt()).isEqualTo(OLD);
            assertThat(item.metadata().year()).isEqualTo(1985); assertThat(item.availability().enabled()).isFalse();
        });
        assertThat(report.items().get(0).availability().known()).isFalse();
        assertThat(report.items().get(1).availability().identityKnown()).isFalse();
        assertThat(report.items().get(2).availability().stale()).isFalse();
        assertThat(report.items().get(2).availability().offers()).isEmpty();
        var failed = report.items().get(3).availability();
        assertThat(failed.known()).isTrue(); assertThat(failed.stale()).isTrue();
        assertThat(failed.offers()).containsExactly(new FrontendRecommendations.Offer("Serviço fictício", "Assinatura adicional", "Canal fictício"));
        assertThat(failed.warning()).contains("dados anteriores preservados");
        assertThat(failed.fetchedAt()).isEqualTo(OLD);
        assertThat(report.items().get(4).availability().known()).isFalse();
        assertThat(report.pool().refresh().failed()).isTrue();
        assertThat(report.pool().stale()).isTrue();
        assertThat(rows()).isEqualTo(before);
        verifyNoInteractions(wikidata); verify(source, never()).lookup(any());
    }

    @Test void oneReadOnlySnapshotKeepsRankingInterestAndAvailabilityConsistentDuringConcurrentChanges() throws Exception {
        var film = film(1, false); repository.replace(List.of(film), Instant.now());
        var read = new CountDownLatch(1); var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            var ranking = invocation.callRealMethod();
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            read.countDown(); assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return ranking;
        }).when(candidates).recommendations();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var request = executor.submit(() -> frontend.recommendations(false, 0));
            try {
                assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();
                repository.saveInterest(film.id(), "content-v3", 0);
                var now = Instant.now();
                availability.save(film.id(), new Entry(new Result("tt1234567", List.of()), now, now.plusSeconds(3600), now, null));
            } finally { resume.countDown(); }
            var report = request.get(10, TimeUnit.SECONDS);
            assertThat(report.interestCount()).isZero(); assertThat(report.items().getFirst().interested()).isFalse();
            assertThat(report.items().getFirst().availability().known()).isFalse();
            reset(candidates);
            var next = frontend.recommendations(false, 0);
            assertThat(next.interestCount()).isOne(); assertThat(next.items().getFirst().interested()).isTrue();
            assertThat(next.items().getFirst().availability().known()).isTrue();
        } finally { reset(candidates); }
    }

    @Test void realHttpExposesOnlyReadDataAndSafePageErrorsWithPrivateHeaders() throws Exception {
        repository.replace(List.of(film(1, false)), Instant.now());
        try (var client = HttpClient.newHttpClient()) {
            for (String path : List.of("/api/frontend/recommendations", "/api/frontend/recommendations/rewatch?page=1")) {
                var response = get(client, path);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
                assertThat(response.headers().firstValue("Content-Security-Policy").orElseThrow()).doesNotContain("unsafe-");
                assertThat(response.body()).doesNotContain("artifact", "sha256", "scoreTenths", "commandId", "interestId");
                var body = JsonMapper.builder().build().readTree(response.body());
                assertThat(body.path("items").size()).isEqualTo(path.contains("rewatch") ? 0 : 1);
                if (!path.contains("rewatch")) {
                    assertThat(body.path("items").get(0).has("version")).isFalse();
                    assertThat(body.path("items").get(0).path("availability").path("known").asBoolean()).isFalse();
                }
            }
            for (String page : List.of("bad", "1.5", "-1", "1000001", "2147483648")) {
                var response = get(client, "/api/frontend/recommendations/rewatch?page=" + page);
                assertThat(response.statusCode()).isEqualTo(400);
                assertThat(response.headers().firstValue("Content-Type").orElseThrow()).contains("application/json");
                assertThat(response.body()).contains("Página inválida").doesNotContain("stackTrace", "java.lang");
            }
        }
    }

    HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

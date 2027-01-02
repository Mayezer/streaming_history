package com.mayezer.streaminghistory;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.recommendations.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key=", "recommender.auto-learning.initial-ms=86400000"})
class ModelIntegrationTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    @Autowired ModelService models;
    @MockitoSpyBean ModelRepository repository;
    @Autowired CandidateService candidates;
    @Autowired TrainingService training;
    @Autowired CatalogRepository catalog;
    @Autowired RatingService ratings;
    @Autowired RecommendationRatingService recommendationRatings;
    @Autowired AutomaticTrainer automaticTrainer;
    @Autowired com.mayezer.streaminghistory.frontend.FrontendDiscoveryService frontendDiscovery;
    @Autowired com.mayezer.streaminghistory.frontend.FrontendControlService controls;
    @Autowired javax.sql.DataSource database;
    @Autowired com.mayezer.streaminghistory.history.HistoryService history;
    @Autowired Environment env;
    @MockitoSpyBean JdbcTemplate jdbc;
    @Value("${local.server.port}") int port;
    TrainingDataset.Dataset data;
    byte[] artifact;
    final List<UUID> movies = new ArrayList<>();

    @BeforeEach void seedFictionalExperimentOnlyInDisposableDatabase() throws Exception {
        data = JSON.treeToValue(JSON.readTree(Files.readString(Path.of("training/fixtures/experiment.json"))).path("dataset"), TrainingDataset.Dataset.class);
        for (var m : data.inputs().catalog()) {
            catalog.save(new Snapshot(new Film(m.externalId(), "<Filme fictício>", null, 2026, null, null,
                    m.genres().stream().map(g -> new Named(g, "<Gênero fictício>")).toList(),
                    m.directors().stream().map(d -> new Named(d, "Direção fictícia")).toList(), m.revision(), m.productionCountries()), m.fetchedAt(), m.expiresAt()));
        }
        for (var p : data.inputs().personal()) {
            movies.add(p.movieId());
            jdbc.update("INSERT INTO movie(id,user_title) VALUES (?, 'Fictício')", p.movieId());
            jdbc.update("INSERT INTO movie_external_identity(movie_id,provider,media_type,external_id) VALUES (?,'WIKIDATA','MOVIE',?)", p.movieId(), p.externalId());
            jdbc.update("INSERT INTO personal_rating(movie_id,score_tenths,version,updated_at) VALUES (?,?,0,?)", p.movieId(), p.scoreTenths(), Timestamp.from(p.ratingUpdatedAt()));
            for (var date : p.dates()) jdbc.update("INSERT INTO viewing_event(id,movie_id,observed_date,time_precision,completion,origin) VALUES (?,?,?,'DATE','UNKNOWN','MANUAL')", UUID.randomUUID(), p.movieId(), date);
        }
        for (String id : data.inputs().poolIds()) jdbc.update("INSERT INTO candidate_pool VALUES ('WIKIDATA',?)", id);
        assertThat(training.snapshot().snapshotSha256()).isEqualTo(data.snapshotSha256());
        var node = (ObjectNode) JSON.readTree(Files.readAllBytes(Path.of("build/model-parity.json"))).path("model");
        // Apenas o cenário de aceitação usa o marcador personal; os dados desta classe são inteiramente fictícios.
        node.put("dataKind", "personal");
        artifact = JSON.writeValueAsBytes(node);
    }

    @AfterEach void cleanup() {
        models.deactivate();
        jdbc.update("DELETE FROM recommendation_interest");
        for (String id : data.inputs().poolIds()) jdbc.update("DELETE FROM candidate_pool WHERE external_id = ?", id);
        for (UUID id : movies) {
            jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
        for (var m : data.inputs().catalog()) jdbc.update("DELETE FROM catalog_metadata WHERE external_id = ?", m.externalId());
    }

    static String hash(byte[] raw) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)); }
    void activate() throws Exception { models.activate(artifact, hash(artifact), true); }

    @Test void angularDiscoveryPreservesActiveTrainedScoresReasonsAndStaleFallbackWithoutChangingModel() throws Exception {
        activate();
        var stored = repository.active().orElseThrow();
        var expected = candidates.recommendations();
        var report = frontendDiscovery.recommendations(false, 0);
        assertThat(report.mode()).isEqualTo("TRAINED");
        assertThat(report.model().state()).isEqualTo("ACTIVE");
        assertThat(report.model().inUse()).isTrue();
        assertThat(report.strategy()).isEqualTo(expected.strategy());
        for (int i = 0; i < report.items().size(); i++) {
            var item = report.items().get(i); var suggestion = expected.items().get(i);
            assertThat(item.id()).isEqualTo(suggestion.candidate().snapshot().film().id());
            assertThat(item.score()).isEqualTo(suggestion.score());
            assertThat(item.modelReasons()).extracting(r -> r.value())
                    .containsExactlyElementsOf(suggestion.modelContributions().stream().map(r -> r.value()).toList());
        }
        ratings.save(movies.getFirst(), "10", ratings.rating(movies.getFirst()).version());
        var stale = frontendDiscovery.recommendations(false, 0);
        assertThat(stale.model().state()).isEqualTo("STALE"); assertThat(stale.model().inUse()).isFalse();
        assertThat(stale.strategy()).isEqualTo("content-v3");
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(stored.artifact());
        assertThat(repository.active().orElseThrow().activatedAt()).isEqualTo(stored.activatedAt());
    }

    AutomaticLearningWorker automaticWorker(AutomaticTrainer trainer) {
        return new AutomaticLearningWorker(database, training, models, repository, trainer);
    }

    @Test void comparisonPreservesTheModelAndPersonalDataAndRendersActualOfflineMetricsOverHttp() throws Exception {
        activate();
        var before = personalRows();
        var stored = repository.active().orElseThrow();
        var inputs = training.snapshot().inputs();
        var result = candidates.comparison();
        assertThat(result.activeStrategy()).isEqualTo(models.status().version());
        assertThat(result.modelStatus().test()).isEqualTo(models.status().test());
        assertThat(result.strategies()).hasSize(4).allSatisfy(s -> {
            assertThat(s.items()).extracting(item -> item.candidate().snapshot().film().id())
                    .containsExactlyInAnyOrder("Q11", "Q12", "Q13");
            assertThat(s.sharedWithContent()).isEqualTo(3);
        });
        assertThat(result.strategies().getFirst().items()).isEqualTo(candidates.recommendations().items());
        assertThat(result.strategies().getLast().items()).extracting(s -> s.candidate().snapshot().film().id())
                .containsExactly("Q11", "Q12", "Q13");
        try (var client = HttpClient.newHttpClient()) {
            var page = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/frontend/recommendations/comparison"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
            var contract = JsonMapper.builder().build().readTree(page.body());
            assertThat(contract.path("model").path("test").path("mae").asDouble()).isEqualTo(models.status().test().mae());
            assertThat(contract.path("model").path("test").path("meanMae").asDouble()).isEqualTo(models.status().test().meanMae());
            assertThat(contract.path("strategies").size()).isEqualTo(4);
            assertThat(page.body()).contains("general-id-v1", "<Filme fictício>").doesNotContain("<form");

        }
        assertThat(personalRows()).isEqualTo(before);
        assertThat(training.snapshot().inputs()).isEqualTo(inputs);
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(stored.artifact());
        assertThat(repository.active().orElseThrow().activatedAt()).isEqualTo(stored.activatedAt());
        assertThat(repository.automaticEnabled()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recommendation_interest", Integer.class)).isZero();
    }

    @Test void comparisonKeepsBothRankingsInOneReadOnlySnapshotDuringAConcurrentRatingEdit() throws Exception {
        activate();
        var before = candidates.comparison();
        try (var executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                executor.submit(() -> ratings.save(movies.getFirst(), "10", ratings.rating(movies.getFirst()).version())).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).doCallRealMethod().when(repository).active();
            var result = candidates.comparison();
            assertThat(result.modelStatus().state()).isEqualTo("ACTIVE");
            assertThat(result.strategies()).isEqualTo(before.strategies());
            var next = candidates.comparison();
            assertThat(next.modelStatus().state()).isEqualTo("STALE");
            assertThat(next.activeStrategy()).isEqualTo("content-v3");
            assertThat(next.strategies()).extracting(RecommendationComparison.Strategy::version)
                    .containsExactly("content-v3", "declared-genres-v1", "general-id-v1");
        }
    }

    @Test void correctedCountriesApplyToFallbackAndRetainedModelsIncludingEveryStrategy() throws Exception {
        activate();
        jdbc.update("""
                UPDATE catalog_metadata SET document = jsonb_set(document, '{productionCountries,ids}', '["Q668"]')
                WHERE external_id IN ('Q11','Q12')""");
        jdbc.update("UPDATE catalog_metadata SET document = document - 'productionCountries' WHERE external_id = 'Q13'");
        assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("STALE");
        assertThat(candidates.comparison().strategies()).hasSize(3).allMatch(strategy -> strategy.items().isEmpty());
        models.enableAutomatic();
        assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("UPDATING");
        assertThat(candidates.comparison().strategies()).hasSize(4).allMatch(strategy -> strategy.items().isEmpty());
    }

    @Test void correctedYearsApplyToFallbackAndRetainedModelIncludingEveryComparisonStrategy() throws Exception {
        activate();
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', '1984'), fetched_at = fetched_at + interval '1 second' WHERE external_id = 'Q11'");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', 'null') WHERE external_id = 'Q12'");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', '1985') WHERE external_id = 'Q13'");
        assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("STALE");
        assertThat(candidates.comparison().strategies()).hasSize(3).allSatisfy(strategy ->
                assertThat(strategy.items()).extracting(s -> s.candidate().snapshot().film().id()).containsExactly("Q13"));
        models.enableAutomatic();
        assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("UPDATING");
        assertThat(candidates.comparison().strategies()).hasSize(4).allSatisfy(strategy ->
                assertThat(strategy.items()).extracting(s -> s.candidate().snapshot().film().id()).containsExactly("Q13"));
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{year}', '1984') WHERE external_id = 'Q13'");
        assertThat(candidates.recommendations().mode()).isEqualTo(CandidateData.Mode.EMPTY);
        assertThat(candidates.comparison().strategies()).allSatisfy(strategy -> assertThat(strategy.items()).isEmpty());
    }

    @Test void comparisonAppliesRatedOnlyViewedOnlyAndDismissedExclusionsToEveryStrategy() throws Exception {
        activate();
        UUID rated = UUID.randomUUID(); movies.add(rated);
        jdbc.update("INSERT INTO movie(id,user_title) VALUES (?, 'Avaliado sem consumo fictício')", rated);
        jdbc.update("INSERT INTO movie_external_identity(movie_id,provider,media_type,external_id) VALUES (?,'WIKIDATA','MOVIE','Q11')", rated);
        ratings.save(rated, "0", 0L);
        recommendationRatings.save("Q12", "10", 0L, null);
        UUID viewed = catalog.localId("Q12").orElseThrow(); movies.add(viewed);
        ratings.delete(viewed, ratings.rating(viewed).version());
        candidates.dismiss("Q13", 0L);
        movies.add(candidates.feedback(0).items().getFirst().movieId());
        var before = personalRows();
        var result = candidates.comparison();
        assertThat(result.pool().total()).isEqualTo(data.inputs().poolIds().size());
        assertThat(result.pool().items()).isEmpty();
        assertThat(result.strategies()).allSatisfy(s -> assertThat(s.items()).isEmpty());
        assertThat(personalRows()).isEqualTo(before);
    }

    @Test void automaticLearningFitsEveryRatingAndUpdatesAfterEditAndRemovalWithoutManualActivation() throws Exception {
        var before = personalRows();
        var worker = automaticWorker(automaticTrainer);
        models.enableAutomatic();
        worker.update();
        assertThat(models.automaticStatus().state()).isEqualTo("READY");
        var first = models.status();
        assertThat(first.state()).isEqualTo("ACTIVE");
        assertThat(first.version()).startsWith("ridge-v6-");
        assertThat(first.trainingCount()).isEqualTo(10);
        assertThat(first.validation()).isNull();
        assertThat(first.test()).isNull();
        assertThat(personalRows()).isEqualTo(before);
        var stored = repository.active().orElseThrow();
        worker.update();
        assertThat(repository.active().orElseThrow().activatedAt()).isEqualTo(stored.activatedAt());
        var heldout = data.inputs().personal().stream().filter(p -> data.split().test().contains(p.externalId())).findFirst().orElseThrow();
        ratings.save(heldout.movieId(), heldout.scoreTenths() == 0 ? "10" : "0", ratings.rating(heldout.movieId()).version());
        assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("UPDATING");
        assertThat(candidates.recommendations().strategy()).isEqualTo(first.version());
        worker.update();
        assertThat(models.status().state()).isEqualTo("ACTIVE");
        assertThat(models.status().version()).isNotEqualTo(first.version());
        var edited = repository.active().orElseThrow();
        assertThat(JSON.readTree(edited.artifact()).path("parameters")).isNotEqualTo(JSON.readTree(stored.artifact()).path("parameters"));
        ratings.delete(heldout.movieId(), ratings.rating(heldout.movieId()).version());
        worker.update();
        assertThat(models.status().trainingCount()).isEqualTo(9);
        assertThat(models.status().version()).isNotEqualTo(first.version());
        assertThat(new ModelRepository(jdbc).automaticEnabled()).isTrue();
        models.deactivate();
        worker.update();
        assertThat(repository.active()).isEmpty();
        assertThat(models.automaticStatus().enabled()).isFalse();
    }

    @Test void failedOrObsoleteTrainingPreservesThePreviousModelAndRetriesTheLatestNotes() throws Exception {
        activate();
        var previous = repository.active().orElseThrow();
        models.enableAutomatic();
        var broken = org.mockito.Mockito.mock(AutomaticTrainer.class);
        org.mockito.Mockito.when(broken.train(org.mockito.ArgumentMatchers.any())).thenThrow(new java.io.IOException("FICTIONAL_FAILURE"));
        automaticWorker(broken).update();
        assertThat(models.automaticStatus().state()).isEqualTo("FAILED");
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(previous.artifact());
        assertThat(candidates.recommendations().strategy()).startsWith("ridge-v5-");
        var completed = automaticTrainer.train(training.snapshot());
        ratings.save(movies.getFirst(), "9,5", ratings.rating(movies.getFirst()).version());
        assertThatThrownBy(() -> models.activateAutomatically(completed.bytes(), completed.checksum())).isInstanceOf(HistoryProblem.class);
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(previous.artifact());
        automaticWorker(automaticTrainer).update();
        assertThat(models.status().state()).isEqualTo("ACTIVE");
        assertThat(models.status().version()).startsWith("ridge-v6-");
        var latest = automaticTrainer.train(training.snapshot());
        models.deactivate();
        assertThatThrownBy(() -> models.activateAutomatically(latest.bytes(), latest.checksum())).isInstanceOf(HistoryProblem.class);
        assertThat(repository.active()).isEmpty();
    }

    @Test void discoveryAndRewatchAreDisjointAndRewatchPrioritizesSavedRatings() {
        recommendationRatings.save("Q11", "10", 0L, null);
        UUID movie = catalog.localId("Q11").orElseThrow(); movies.add(movie);
        var discovered = candidates.recommendations().items().stream().map(s -> s.candidate().snapshot().film().id()).toList();
        var rewatch = candidates.rewatchRecommendations().items();
        assertThat(rewatch).isNotEmpty().noneMatch(s -> discovered.contains(s.candidate().snapshot().film().id()));
        assertThat(rewatch).anyMatch(s -> s.candidate().snapshot().film().id().equals("Q11"));
        for (int i = 1; i < rewatch.size(); i++) {
            int current = rewatch.get(i).candidate().scoreTenths() == null ? -1 : rewatch.get(i).candidate().scoreTenths();
            int previous = rewatch.get(i - 1).candidate().scoreTenths() == null ? -1 : rewatch.get(i - 1).candidate().scoreTenths();
            assertThat(previous).isGreaterThanOrEqualTo(current);
        }
        assertThat(recommendationRatings.form("Q11").rating().scoreTenths()).isEqualTo(100);
        candidates.markInterest("Q11", "content-v3", true);
        assertThat(candidates.interests("content-v3")).containsKey("Q11");
        assertThatThrownBy(() -> candidates.markInterest("Q11", "content-v3")).isInstanceOf(HistoryProblem.class);
    }

    @Test void interestPersistsWithoutChangingScoresTrainingInputsOrTheActiveModel() throws Exception {
        activate();
        var before = personalRows();
        var snapshot = training.snapshot().snapshotSha256();
        var item = candidates.recommendations().items().getFirst();
        String id = item.candidate().snapshot().film().id();
        String strategy = candidates.recommendations().strategy();
        candidates.markInterest(id, strategy);
        var saved = candidates.interests(strategy).get(id);
        assertThat(saved.score()).isEqualTo(item.score());
        assertThat(saved.createdAt()).isNotNull();
        candidates.markInterest(id, strategy);
        assertThat(new CandidateRepository(jdbc, catalog).interests(strategy)).hasSize(1).containsValue(saved);
        assertThat(training.snapshot().snapshotSha256()).isEqualTo(snapshot);
        assertThat(models.status().state()).isEqualTo("ACTIVE");
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(artifact);
        assertThat(candidates.recommendations().items()).contains(item);
        assertThat(personalRows()).isEqualTo(before);
        try (var client = HttpClient.newHttpClient()) {
            var page = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/frontend/recommendations")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200);
            var contract = JsonMapper.builder().build().readTree(page.body());
            assertThat(contract.path("interestCount").asInt()).isEqualTo(1);
            assertThat(contract.path("items").toString()).contains("\"interested\":true");
        }
        candidates.undoInterest(id, strategy, saved.id());
        assertThat(candidates.interests(strategy)).isEmpty();
        assertThat(training.snapshot().snapshotSha256()).isEqualTo(snapshot);
        assertThat(models.status().state()).isEqualTo("ACTIVE");
    }

    @Test void interestIsScopedToTheModelAndOldUndoCannotRemoveANewerRegistration() throws Exception {
        activate();
        String strategy = candidates.recommendations().strategy();
        candidates.markInterest("Q11", strategy);
        var old = candidates.interests(strategy).get("Q11");
        candidates.undoInterest("Q11", strategy, old.id());
        candidates.markInterest("Q11", strategy);
        var current = candidates.interests(strategy).get("Q11");
        assertThat(current.id()).isNotEqualTo(old.id());
        assertThatThrownBy(() -> candidates.undoInterest("Q11", strategy, old.id())).isInstanceOf(HistoryProblem.class);
        assertThat(candidates.interests(strategy)).containsValue(current);
        models.deactivate();
        assertThat(candidates.interests(candidates.recommendations().strategy())).isEmpty();
        assertThatThrownBy(() -> candidates.markInterest("Q11", strategy)).isInstanceOf(HistoryProblem.class);
        candidates.markInterest("Q11", "content-v3");
        activate();
        assertThat(candidates.interests(candidates.recommendations().strategy())).hasSize(1).containsValue(current);
        assertThat(candidates.interests("content-v3")).hasSize(1);
    }

    @Test void concurrentInterestClicksCountOnlyOnceAndNeverCreateAPersonalMovie() throws Exception {
        activate();
        var before = personalRows();
        String strategy = candidates.recommendations().strategy();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> candidates.markInterest("Q11", strategy));
            var b = executor.submit(() -> candidates.markInterest("Q11", strategy));
            a.get(10, TimeUnit.SECONDS); b.get(10, TimeUnit.SECONDS);
        }
        assertThat(candidates.interests(strategy)).hasSize(1);
        assertThat(personalRows()).isEqualTo(before);
        assertThat(models.status().state()).isEqualTo("ACTIVE");
    }

    @Test void savingARatingCreatesOneUnknownDateViewingAndExcludesTheMovieImmediately() throws Exception {
        activate();
        var before = personalRows();
        recommendationRatings.form("Q11");
        assertThat(personalRows()).isEqualTo(before);
        recommendationRatings.save("Q11", "7,5", 0L, null);
        UUID movie = catalog.localId("Q11").orElseThrow(); movies.add(movie);
        assertThat(ratings.rating(movie).scoreTenths()).isEqualTo(75);
        assertThat(history.summary(movie).total()).isOne();
        var event = history.viewings(movie, 0).items().getFirst();
        assertThat(event.observedDate()).isNull();
        assertThat(event.timePrecision()).isEqualTo(com.mayezer.streaminghistory.history.HistoryData.Precision.UNKNOWN);
        assertThat(history.add(com.mayezer.streaminghistory.history.HistoryData.ViewingForm.from(event))).isEqualTo(event.id());
        var all = new com.mayezer.streaminghistory.history.HistoryData.Filter(null, null, null, null, null, null, "last", 0, null, null, null, null, null);
        assertThat(history.history(all).items()).anyMatch(s -> s.id().equals(movie) && s.total() == 1 && s.lastDate() == null);
        var dated = new com.mayezer.streaminghistory.history.HistoryData.Filter(null, java.time.LocalDate.of(2020, 1, 1),
                java.time.LocalDate.of(2030, 1, 1), null, null, null, "last", 0, null, null, null, null, null);
        assertThat(history.history(dated).items()).noneMatch(s -> s.id().equals(movie));
        assertThat(candidates.recommendations().items()).noneMatch(s -> s.candidate().snapshot().film().id().equals("Q11"));
        assertThat(training.snapshot().inputs().personal()).filteredOn(p -> "Q11".equals(p.externalId()))
                .singleElement().satisfies(p -> assertThat(p.dates()).containsExactly((java.time.LocalDate) null));
        assertThat(models.status().state()).isEqualTo("STALE");
        recommendationRatings.save("Q11", "10", ratings.rating(movie).version(), null);
        assertThat(history.summary(movie).total()).isOne();
        assertThat(history.viewings(movie, 0).items().getFirst().id()).isEqualTo(event.id());
        try (var client = HttpClient.newHttpClient()) {
            for (String path : List.of("/api/frontend/movies/" + movie, "/api/frontend/history", "/api/frontend/viewings/" + event.id() + "/edit", "/api/frontend/viewings/" + event.id() + "/delete")) {
                var page = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
                assertThat(page.statusCode()).as(path).isEqualTo(200);
                if (path.endsWith("/history")) assertThat(page.body()).contains("\"lastDate\":null");
                else assertThat(page.body()).contains("\"observedDate\":null");
            }
        }
    }

    @Test void datedRatingRecordsTheChosenDateAndInvalidDatesRollBackTheWholeOperation() {
        var snapshot = training.snapshot().snapshotSha256();
        assertThatThrownBy(() -> recommendationRatings.save("Q11", "10", 0L, java.time.LocalDate.of(10000, 1, 1)))
                .isInstanceOf(HistoryProblem.class);
        assertThat(training.snapshot().snapshotSha256()).isEqualTo(snapshot);
        assertThat(catalog.localId("Q11")).isEmpty();
        assertThatThrownBy(() -> recommendationRatings.save("Q11", "11", 0L, null)).isInstanceOf(HistoryProblem.class);
        assertThat(training.snapshot().snapshotSha256()).isEqualTo(snapshot);
        var date = java.time.LocalDate.of(2026, 12, 1);
        recommendationRatings.save("Q11", "0", 0L, date);
        UUID movie = catalog.localId("Q11").orElseThrow(); movies.add(movie);
        assertThat(ratings.rating(movie).scoreTenths()).isZero();
        assertThat(history.summary(movie).lastDate()).isEqualTo(date);
        assertThat(history.viewings(movie, 0).items().getFirst().timePrecision())
                .isEqualTo(com.mayezer.streaminghistory.history.HistoryData.Precision.DATE);
        assertThatThrownBy(() -> recommendationRatings.save("Q11", "10", 0L, date)).isInstanceOf(HistoryProblem.class);
        assertThat(history.summary(movie).total()).isOne();
    }

    @Test void upgradingV9PreservesTheActiveArtifactAndAllPersonalRows() throws Exception {
        String schema = "interest_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url"), user = env.getRequiredProperty("spring.datasource.username"), password = env.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("9").load().migrate();
            UUID movie = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id,user_title) VALUES (?, 'Anterior fictício')", movie);
            jdbc.update("INSERT INTO " + schema + ".personal_rating(movie_id,score_tenths,version) VALUES (?,0,0)", movie);
            jdbc.update("INSERT INTO " + schema + ".recommendation_model(artifact,sha256) VALUES (?,?)", artifact, hash(artifact));
            var tables = List.of("movie", "personal_rating", "recommendation_model");
            var before = tables.stream().map(t -> jdbc.queryForList("SELECT to_jsonb(r)::text FROM " + schema + "." + t + " r", String.class)).toList();
            var flyway = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(9);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(tables.stream().map(t -> jdbc.queryForList("SELECT to_jsonb(r)::text FROM " + schema + "." + t + " r", String.class)).toList()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".recommendation_interest", Integer.class)).isZero();
            jdbc.update("INSERT INTO " + schema + ".viewing_event(id,movie_id,time_precision,completion,origin) VALUES (?,?,'UNKNOWN','UNKNOWN','MANUAL')", UUID.randomUUID(), movie);
            assertThat(jdbc.queryForObject("SELECT observed_date IS NULL FROM " + schema + ".viewing_event", Boolean.class)).isTrue();
            assertThatThrownBy(() -> jdbc.update("INSERT INTO " + schema + ".viewing_event(id,movie_id,time_precision,completion,origin) VALUES (?,?,'DATE','UNKNOWN','MANUAL')", UUID.randomUUID(), movie))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    List<Object> personalRows() {
        return new ArrayList<>(List.of(jdbc.queryForList("SELECT * FROM movie ORDER BY id"),
                jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id"),
                jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id"), jdbc.queryForList("SELECT * FROM recommendation_feedback ORDER BY movie_id")));
    }

    @Test void activationSurvivesNewServiceAndPreservesPersonalDataAndActualPythonOrder() throws Exception {
        var before = personalRows();
        activate();
        var stored = repository.active().orElseThrow();
        assertThat(stored.artifact()).isEqualTo(artifact);
        assertThat(stored.sha256()).isEqualTo(hash(artifact));
        assertThat(new ModelService(new ModelRepository(jdbc), training, new com.mayezer.streaminghistory.recommendations.GenrePreferenceService(jdbc)).status().state()).isEqualTo("ACTIVE");
        var result = candidates.recommendations();
        var expected = JSON.readTree(artifact).path("candidateComparison").path("ridge");
        assertThat(result.strategy()).startsWith("ridge-v5-");
        assertThat(result.items()).extracting(s -> s.candidate().snapshot().film().id())
                .containsExactly(expected.get(0).path("externalId").asText(), expected.get(1).path("externalId").asText(), expected.get(2).path("externalId").asText());
        for (int i = 0; i < result.items().size(); i++) assertThat(result.items().get(i).score()).isCloseTo(expected.get(i).path("score").asDouble(), within(1e-9));
        assertThat(result.items()).allSatisfy(item -> assertThat(item.contributions()).isEmpty());
        assertThat(personalRows()).isEqualTo(before);
    }

    @Test void invalidAndStaleReplacementPreservePreviousArtifactAndDeactivationPreservesInputs() throws Exception {
        activate();
        var before = repository.active().orElseThrow();
        assertThatThrownBy(() -> models.activate(artifact, "0".repeat(64), true)).isInstanceOf(HistoryProblem.class);
        var stale = (ObjectNode) JSON.readTree(artifact); stale.put("snapshotSha256", "0".repeat(64));
        byte[] raw = JSON.writeValueAsBytes(stale);
        assertThatThrownBy(() -> models.activate(raw, hash(raw), true)).isInstanceOf(HistoryProblem.class);
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(before.artifact());
        assertThat(repository.active().orElseThrow().activatedAt()).isEqualTo(before.activatedAt());
        var inputs = training.snapshot().inputs();
        models.deactivate();
        assertThat(candidates.recommendations().strategy()).isEqualTo("content-v3");
        assertThat(training.snapshot().inputs()).isEqualTo(inputs);
    }

    @Test void writeFailureAfterReplacementRollsBackTheModel() throws Exception {
        activate();
        var before = repository.active().orElseThrow();
        doAnswer(invocation -> { invocation.callRealMethod(); throw new IllegalStateException("FICTITIOUS_FAILURE_AFTER_WRITE"); })
                .doCallRealMethod().when(repository).activate(org.mockito.ArgumentMatchers.any(byte[].class), org.mockito.ArgumentMatchers.anyString());
        assertThatThrownBy(this::activate).isInstanceOf(org.springframework.dao.InvalidDataAccessApiUsageException.class)
                .hasRootCauseMessage("FICTITIOUS_FAILURE_AFTER_WRITE");
        assertThat(repository.active().orElseThrow().artifact()).isEqualTo(before.artifact());
        assertThat(repository.active().orElseThrow().activatedAt()).isEqualTo(before.activatedAt());
    }

    @Test void ratingMetadataPoolAndNewInventoryChangesTriggerFallbackOnNextRequest() throws Exception {
        activate();
        ratings.save(movies.getFirst(), "10", ratings.rating(movies.getFirst()).version());
        assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("STALE");
        assertThat(candidates.recommendations().strategy()).isEqualTo("content-v3");
        // Repor o input fictício original permite testar cada causa isoladamente com os mesmos pesos.
        jdbc.update("UPDATE personal_rating SET score_tenths = 50, updated_at = ? WHERE movie_id = ?", Timestamp.from(data.inputs().personal().getFirst().ratingUpdatedAt()), movies.getFirst());
        assertThat(models.status().state()).isEqualTo("ACTIVE");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{revision}', '2') WHERE external_id = 'Q11'");
        assertThat(models.status().state()).isEqualTo("STALE");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document, '{revision}', '1') WHERE external_id = 'Q11'");
        jdbc.update("DELETE FROM candidate_pool WHERE external_id = 'Q13'");
        assertThat(models.status().state()).isEqualTo("STALE");
        jdbc.update("INSERT INTO candidate_pool VALUES ('WIKIDATA','Q13')");
        UUID added = UUID.randomUUID(); movies.add(added);
        jdbc.update("INSERT INTO movie(id,user_title) VALUES (?, 'Inventário fictício novo')", added);
        assertThat(models.status().state()).isEqualTo("STALE");
    }

    @Test void feedbackAndViewingExclusionsApplyImmediatelyAndUndoUsesCurrentData() throws Exception {
        activate();
        candidates.dismiss("Q11", 0L);
        var result = candidates.recommendations();
        assertThat(result.modelStatus().state()).isEqualTo("STALE");
        assertThat(result.items()).noneMatch(s -> s.candidate().snapshot().film().id().equals("Q11"));
        var feedback = candidates.feedback(0).items().getFirst(); movies.add(feedback.movieId());
        candidates.undoFeedback(feedback.movieId(), feedback.version());
        assertThat(candidates.recommendations().items()).anyMatch(s -> s.candidate().snapshot().film().id().equals("Q11"));
        jdbc.update("INSERT INTO viewing_event(id,movie_id,observed_date,time_precision,completion,origin) VALUES (?,?,'2026-12-01','DATE','UNKNOWN','MANUAL')", UUID.randomUUID(), feedback.movieId());
        assertThat(candidates.recommendations().items()).noneMatch(s -> s.candidate().snapshot().film().id().equals("Q11"));
    }

    @Test void corruptStoredModelFallsBackWithoutMutatingPersonalRows() throws Exception {
        activate(); var before = personalRows();
        jdbc.update("UPDATE recommendation_model SET artifact = ?", "{}".getBytes(StandardCharsets.UTF_8));
        assertThat(candidates.recommendations().strategy()).isEqualTo("content-v3");
        assertThat(models.status().state()).isEqualTo("INVALID");
        assertThat(personalRows()).isEqualTo(before);
    }

    @Test void rankingReadsModelPoolAndFingerprintInOneConsistentSnapshot() throws Exception {
        activate();
        try (var executor = Executors.newSingleThreadExecutor()) {
            String sql = "SELECT artifact, sha256, activated_at FROM recommendation_model WHERE singleton";
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                executor.submit(() -> ratings.save(movies.getFirst(), "10", ratings.rating(movies.getFirst()).version())).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).doCallRealMethod().when(jdbc).query(org.mockito.ArgumentMatchers.eq(sql), org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<ModelRepository.Stored>>any());
            assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("ACTIVE");
            assertThat(candidates.recommendations().modelStatus().state()).isEqualTo("STALE");
        }
    }

    @Test void realHttpMultipartActivationAndRecommendationsKeepSessionCsrfAndEscapedContributions() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        URI page = URI.create("http://127.0.0.1:" + port + "/api/frontend/recommendations/model");
        var response = client.send(HttpRequest.newBuilder(page).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        String token = HttpContract.csrf(response.body());
        String boundary = "fictional-model-boundary";
        String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"_csrf\"\r\n\r\n" + token
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"reviewed\"\r\n\r\ntrue"
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"artifact\"; filename=\"model.json\"\r\nContent-Type: application/json\r\n\r\n" + new String(artifact, StandardCharsets.UTF_8)
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"checksum\"; filename=\"model.json.sha256\"\r\n\r\n" + hash(artifact) + "  model.json\n"
                + "\r\n--" + boundary + "--\r\n";
        var activated = client.send(HttpRequest.newBuilder(URI.create(page + "/activate"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(activated.statusCode()).isEqualTo(200);
        var recommendations = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/frontend/recommendations")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(recommendations.statusCode()).isEqualTo(200);
        var contract = JsonMapper.builder().build().readTree(recommendations.body());
        assertThat(contract.path("model").path("inUse").asBoolean()).isTrue();
        assertThat(contract.path("model").path("intercept").isNumber()).isTrue();
        assertThat(recommendations.body()).contains("<Gênero fictício>", "modelReasons").doesNotContain("<form");

    }

    @Test void upgradeV8PreservesExistingDataAndStartsWithoutAnActivatedModel() {
        String schema = "model_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url"), user = env.getRequiredProperty("spring.datasource.username"), password = env.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("8").load().migrate();
            UUID movie = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id,user_title) VALUES (?, 'Fictício anterior')", movie);
            jdbc.update("INSERT INTO " + schema + ".personal_rating(movie_id,score_tenths,version) VALUES (?,0,0)", movie);
            var before = jdbc.queryForList("SELECT * FROM " + schema + ".personal_rating");
            var flyway = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(10);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForList("SELECT * FROM " + schema + ".personal_rating")).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".recommendation_model", Integer.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
    @Test void angularControlsPreserveJavaComparisonCoverageMetricsAndPrivateInputs() throws Exception {
        activate(); var before = personalRows(); var stored = repository.active().orElseThrow();
        var csrf = new com.mayezer.streaminghistory.frontend.FrontendMovie.Csrf("X-CSRF-TOKEN", "fixture");
        var form = controls.model(csrf); var coverage = controls.training(csrf); var expected = candidates.comparison();
        assertThat(form.model().inUse()).isTrue(); assertThat(form.model().test().mae()).isEqualTo(models.status().test().mae());
        assertThat(coverage.coverage().zeroRatings()).isEqualTo(training.snapshot().coverage().zeroRatings());
        assertThat(coverage.trainCount()).isEqualTo(training.snapshot().split().train().size());
        assertThat(coverage.blockers()).isEqualTo(training.snapshot().blockers());
        var report = controls.comparison();
        for (int i = 0; i < expected.strategies().size(); i++) {
            var strategy = expected.strategies().get(i); var actual = report.strategies().get(i);
            assertThat(actual.sharedWithContent()).isEqualTo(strategy.sharedWithContent());
            assertThat(actual.genres()).isEqualTo(strategy.genres()); assertThat(actual.directors()).isEqualTo(strategy.directors());
            assertThat(actual.items()).extracting(com.mayezer.streaminghistory.frontend.FrontendControls.Item::id)
                .containsExactlyElementsOf(strategy.items().stream().map(item -> item.candidate().snapshot().film().id()).toList());
            assertThat(actual.items()).extracting(com.mayezer.streaminghistory.frontend.FrontendControls.Item::score)
                .containsExactlyElementsOf(strategy.items().stream().map(CandidateData.Suggestion::score).toList());
        }
        String display = JSON.writeValueAsString(coverage);
        assertThat(display).doesNotContain("snapshotSha256", "movieId", "ratingUpdatedAt", "inputs");
        assertThat(personalRows()).isEqualTo(before); assertThat(repository.active().orElseThrow().artifact()).isEqualTo(stored.artifact());
        ratings.save(movies.getFirst(), "0", ratings.rating(movies.getFirst()).version());
        assertThat(controls.model(csrf).model().state()).isEqualTo("STALE"); assertThat(controls.model(csrf).model().inUse()).isFalse();
        assertThat(controls.comparison().activeStrategy()).isEqualTo("content-v3");
    }

    @Test void angularControlReadsUseOneReadOnlyRepeatableSnapshotEvenDuringConcurrentEdits() throws Exception {
        activate();
        try (var executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                executor.submit(() -> ratings.save(movies.getFirst(), "10", ratings.rating(movies.getFirst()).version())).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).doCallRealMethod().when(repository).active();
            assertThat(controls.comparison().model().state()).isEqualTo("ACTIVE");
            assertThat(controls.comparison().model().state()).isEqualTo("STALE");
        }
    }

    @Test void angularHttpConsentAndDeactivationAreExplicitAndPreserveAllPersonalData() throws Exception {
        activate(); var before = personalRows();
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            String base = "http://127.0.0.1:" + port + "/api/frontend/recommendations/";
            var page = client.send(HttpRequest.newBuilder(URI.create(base + "model")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200); assertThat(page.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
            var token = JSON.readTree(page.body()).path("csrf").path("token").asText();
            for (String action : List.of("automatic", "deactivate")) {
                var uri = URI.create(base + "model/" + action);
                var missingCsrf = client.send(HttpRequest.newBuilder(uri).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("confirmed=true")).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(missingCsrf.statusCode()).isEqualTo(403);
                var unconfirmed = client.send(HttpRequest.newBuilder(uri).header("Content-Type", "application/x-www-form-urlencoded").header("X-CSRF-TOKEN", token)
                    .POST(HttpRequest.BodyPublishers.ofString("")).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(unconfirmed.statusCode()).isEqualTo(422);
                var confirmed = client.send(HttpRequest.newBuilder(uri).header("Content-Type", "application/x-www-form-urlencoded").header("X-CSRF-TOKEN", token)
                    .POST(HttpRequest.BodyPublishers.ofString("confirmed=true")).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(confirmed.statusCode()).isEqualTo(200);
                assertThat(repository.automaticEnabled()).isEqualTo(action.equals("automatic"));
            }
            assertThat(repository.active()).isEmpty(); assertThat(personalRows()).isEqualTo(before);
        }
    }

    @Test void angularAutomaticStatesKeepNoIndependentMetricsAndInvalidModelFallsBack() throws Exception {
        var csrf = new com.mayezer.streaminghistory.frontend.FrontendMovie.Csrf("X-CSRF-TOKEN", "fixture");
        assertThat(controls.model(csrf).model().state()).isEqualTo("ABSENT");
        models.enableAutomatic(); automaticWorker(automaticTrainer).update();
        assertThat(controls.model(csrf).learning().state()).isEqualTo("READY");
        assertThat(controls.model(csrf).model().validation()).isNull(); assertThat(controls.model(csrf).model().test()).isNull();
        ratings.save(movies.getFirst(), "0", ratings.rating(movies.getFirst()).version());
        assertThat(controls.model(csrf).model().state()).isEqualTo("UPDATING"); assertThat(controls.model(csrf).model().inUse()).isTrue();
        jdbc.update("UPDATE recommendation_model SET artifact = ?", "{}".getBytes(StandardCharsets.UTF_8));
        assertThat(controls.model(csrf).model().state()).isEqualTo("INVALID"); assertThat(controls.comparison().activeStrategy()).isEqualTo("content-v3");
    }

    @Test void angularHttpMultipartActivationAndSnapshotKeepExactFilesAndReadFreshInputs() throws Exception {
        var before = personalRows();
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            String base = "http://127.0.0.1:" + port + "/api/frontend/recommendations/";
            var page = client.send(HttpRequest.newBuilder(URI.create(base + "model")).build(), HttpResponse.BodyHandlers.ofString());
            String token = JSON.readTree(page.body()).path("csrf").path("token").asText();
            String multipart = "--fixture\r\nContent-Disposition: form-data; name=\"reviewed\"\r\n\r\ntrue"
                + "\r\n--fixture\r\nContent-Disposition: form-data; name=\"artifact\"; filename=\"model.json\"\r\nContent-Type: application/json\r\n\r\n" + new String(artifact, StandardCharsets.UTF_8)
                + "\r\n--fixture\r\nContent-Disposition: form-data; name=\"checksum\"; filename=\"model.json.sha256\"\r\n\r\n" + hash(artifact) + "  model.json\n\r\n--fixture--\r\n";
            var activated = client.send(HttpRequest.newBuilder(URI.create(base + "model/activate")).header("X-CSRF-TOKEN", token)
                .header("Content-Type", "multipart/form-data; boundary=fixture").POST(HttpRequest.BodyPublishers.ofString(multipart)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(activated.statusCode()).isEqualTo(200); assertThat(repository.active().orElseThrow().artifact()).isEqualTo(artifact);
            assertThat(personalRows()).isEqualTo(before);
            ratings.save(movies.getFirst(), "0", ratings.rating(movies.getFirst()).version());
            var exported = client.send(HttpRequest.newBuilder(URI.create(base + "training/snapshot")).header("X-CSRF-TOKEN", token)
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(exported.statusCode()).isEqualTo(200); assertThat(exported.headers().firstValue("Content-Disposition").orElse("")).contains("attachment;");
            assertThat(JSON.readTree(exported.body()).path("snapshotSha256").asText()).isEqualTo(training.snapshot().snapshotSha256()).isNotEqualTo(data.snapshotSha256());
            var stale = client.send(HttpRequest.newBuilder(URI.create(base + "model/activate")).header("X-CSRF-TOKEN", token)
                .header("Content-Type", "multipart/form-data; boundary=fixture").POST(HttpRequest.BodyPublishers.ofString(multipart)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(stale.statusCode()).isEqualTo(409); assertThat(repository.active().orElseThrow().artifact()).isEqualTo(artifact);
        }
    }

}

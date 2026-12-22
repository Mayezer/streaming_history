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
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class ModelIntegrationTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    @Autowired ModelService models;
    @MockitoSpyBean ModelRepository repository;
    @Autowired CandidateService candidates;
    @Autowired TrainingService training;
    @Autowired CatalogRepository catalog;
    @Autowired RatingService ratings;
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
                    m.directors().stream().map(d -> new Named(d, "Direção fictícia")).toList(), m.revision()), m.fetchedAt(), m.expiresAt()));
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
        repository.deactivate();
        for (String id : data.inputs().poolIds()) jdbc.update("DELETE FROM candidate_pool WHERE external_id = ?", id);
        for (UUID id : movies) {
            jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM recommendation_feedback WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
        for (var m : data.inputs().catalog()) jdbc.update("DELETE FROM catalog_metadata WHERE external_id = ?", m.externalId());
    }

    static String hash(byte[] raw) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)); }
    void activate() throws Exception { models.activate(artifact, hash(artifact), true); }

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
        assertThat(new ModelService(new ModelRepository(jdbc), training).status().state()).isEqualTo("ACTIVE");
        var result = candidates.recommendations();
        var expected = JSON.readTree(artifact).path("candidateComparison").path("ridge");
        assertThat(result.strategy()).startsWith("ridge-v1-");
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
        assertThat(candidates.recommendations().strategy()).isEqualTo("content-v1");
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
        assertThat(candidates.recommendations().strategy()).isEqualTo("content-v1");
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
        assertThat(candidates.recommendations().strategy()).isEqualTo("content-v1");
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
        URI page = URI.create("http://127.0.0.1:" + port + "/recommendations/model");
        var response = client.send(HttpRequest.newBuilder(page).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var token = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(response.body());
        assertThat(token.find()).isTrue();
        String boundary = "fictional-model-boundary";
        String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"_csrf\"\r\n\r\n" + token.group(1)
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"reviewed\"\r\n\r\ntrue"
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"artifact\"; filename=\"model.json\"\r\nContent-Type: application/json\r\n\r\n" + new String(artifact, StandardCharsets.UTF_8)
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"checksum\"; filename=\"model.json.sha256\"\r\n\r\n" + hash(artifact) + "  model.json\n"
                + "\r\n--" + boundary + "--\r\n";
        var activated = client.send(HttpRequest.newBuilder(URI.create(page + "/activate"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(activated.statusCode()).isEqualTo(303);
        var recommendations = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/recommendations")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(recommendations.statusCode()).isEqualTo(200);
        assertThat(recommendations.body()).contains("Modelo treinado ativo", "contribuição aprendida", "&lt;Gênero fictício&gt;", "Intercepto:")
                .doesNotContain("Compartilha gênero", "Sua avaliação usada:", "<Gênero fictício>");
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
            assertThat(flyway.migrate().migrationsExecuted).isOne();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForList("SELECT * FROM " + schema + ".personal_rating")).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".recommendation_model", Integer.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
}

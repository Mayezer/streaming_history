package com.mayezer.streaminghistory;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.ratings.RatingService;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"})
@AutoConfigureMockMvc
@Import(CatalogIntegrationTest.Configuration.class)
class CatalogIntegrationTest {
    static final String ID = "Q900001";
    static final Film FILM = new Film(ID, "Título externo fictício", "Original fictício", 2026, 90,
            "Descrição fictícia", List.of(new Named("Q900002", "Gênero fictício")), List.of(), 7);
    @Autowired CatalogService catalog;
    @Autowired CatalogRepository repository;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired Environment env;
    @Autowired Stub client;
    final java.util.Set<UUID> movies = new java.util.HashSet<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean @Primary Stub catalogClient() { return new Stub(); }
    }
    static class Stub extends WikidataClient {
        boolean failed;
        @Override public Film detail(String id) {
            if (failed) throw new HistoryProblem(503, "Falha externa fictícia");
            return FILM;
        }
        @Override public Search search(String title, int page) { return new Search(List.of(FILM), false); }
    }
    private void cache() {
        Instant now = Instant.now();
        repository.save(new Snapshot(FILM, now, now.plus(Duration.ofHours(24))));
    }
    @AfterEach void cleanup() {
        client.failed = false;
        repository.localId(ID).ifPresent(movies::add);
        for (UUID id : movies) {
            jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM catalog_metadata WHERE provider = 'WIKIDATA' AND external_id IN ('Q900001', 'Q900004')");
    }
    private UUID local() {
        UUID id = history.createMovie("Meu título fictício", 2025);
        movies.add(id);
        return id;
    }

    @Test void approvedBulkImportReusesIdentityAndPreservesPersonalRatingFieldsAndEvents() {
        UUID id = local();
        cache();
        catalog.select(ID, id, true);
        ratings.save(id, "0", 0L);
        UUID viewing = history.add(new ViewingForm(id, UUID.randomUUID(), 0L, LocalDate.of(2026, 12, 1),
                null, null, null, Precision.DATE, "Fonte fictícia", Completion.UNKNOWN, false));
        var eventBefore = history.viewing(viewing);
        var metadataBefore = repository.snapshot(ID);
        var before = jdbc.queryForMap("SELECT * FROM movie WHERE id = ?", id);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
        var loaderRepository = new CatalogRepository(jdbc);
        assertThat(CatalogBulkImport.importFilm(loaderRepository, transaction, FILM)).isEqualTo(id);
        assertThat(CatalogBulkImport.importFilm(loaderRepository, transaction, FILM)).isEqualTo(id);
        assertThat(jdbc.queryForMap("SELECT * FROM movie WHERE id = ?", id)).isEqualTo(before);
        assertThat(ratings.rating(id).scoreTenths()).isZero();
        assertThat(history.summary(id).total()).isOne();
        assertThat(history.viewing(viewing)).isEqualTo(eventBefore);
        assertThat(repository.snapshot(ID).orElseThrow().film()).isEqualTo(metadataBefore.orElseThrow().film());
        assertThat(repository.snapshot(ID).orElseThrow().fetchedAt()).isAfterOrEqualTo(metadataBefore.orElseThrow().fetchedAt());
    }

    @Test void failedBulkAssociationRollsBackNewMetadataMovieAndIdentity() {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
        var failing = new CatalogRepository(jdbc) {
            @Override public UUID associate(String externalId, UUID target) {
                super.associate(externalId, target);
                throw new IllegalStateException("Falha fictícia depois da associação");
            }
        };
        assertThatThrownBy(() -> CatalogBulkImport.importFilm(failing, transaction, FILM)).isInstanceOf(IllegalStateException.class);
        assertThat(repository.localId(ID)).isEmpty();
        assertThat(repository.snapshot(ID)).isEmpty();
    }
    @Test void newCatalogIdentityIsIdempotentAndDoesNotCopyPublicDataIntoPersonalFields() {
        cache();
        UUID id = catalog.select(ID, null, true);
        movies.add(id);
        assertThat(catalog.select(ID, null, true)).isEqualTo(id);
        assertThat(history.movie(id).title()).isEqualTo(FILM.title());
        assertThat(history.search("externo fictício", 2026, 0).items()).extracting(Movie::id).contains(id);
        var row = jdbc.queryForMap("SELECT user_title, user_year FROM movie WHERE id = ?", id);
        assertThat(row.get("user_title")).isNull();
        assertThat(row.get("user_year")).isNull();
        assertThat(history.summary(id).total()).isZero();
        assertThat(ratings.rating(id).scoreTenths()).isNull();
    }
    @Test void associationPreservesPersonalFieldsRatingAndEveryViewing() {
        UUID id = local();
        ratings.save(id, "0", 0L);
        UUID event = history.add(new ViewingForm(id, UUID.randomUUID(), 0L, LocalDate.of(2026, 12, 1),
                null, null, null, Precision.DATE, null, Completion.UNKNOWN, false));
        var before = history.viewing(event);
        cache();
        assertThat(catalog.select(ID, id, true)).isEqualTo(id);
        assertThat(history.movie(id).title()).isEqualTo("Meu título fictício");
        assertThat(history.movie(id).year()).isEqualTo(2025);
        assertThat(history.viewing(event)).isEqualTo(before);
        assertThat(ratings.rating(id).scoreTenths()).isZero();
        assertThat(history.summary(id).total()).isOne();
        assertThat(catalog.local(id).orElseThrow().film()).isEqualTo(FILM);
    }
    @Test void conflictingAssociationsCannotMergeOrReplaceAnExistingIdentity() {
        cache();
        UUID first = local();
        UUID second = local();
        catalog.select(ID, first, true);
        assertThatThrownBy(() -> catalog.select(ID, second, true)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        assertThat(repository.localId(ID)).contains(first);
        assertThat(repository.externalId(second)).isEmpty();
        assertThatThrownBy(() -> repository.associate("Q900004", first)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        assertThat(repository.localId(ID)).contains(first);
    }
    @Test void concurrentSelectionsCreateOnlyOneLocalMovie() throws Exception {
        cache();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<UUID> select = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Início não liberado");
                return catalog.select(ID, null, true);
            };
            var a = executor.submit(select);
            var b = executor.submit(select);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            UUID first = a.get(15, TimeUnit.SECONDS);
            UUID second = b.get(15, TimeUnit.SECONDS);
            movies.add(first); movies.add(second);
            assertThat(first).isEqualTo(second);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie_external_identity WHERE external_id = ?", Long.class, ID)).isOne();
    }
    @Test void outagePreservesSnapshotAndLocalMvcAndMutationRemainAvailable() throws Exception {
        UUID id = local(); cache(); catalog.select(ID, id, true);
        var before = repository.snapshot(ID).orElseThrow();
        client.failed = true;
        assertThat(catalog.detail(ID, true).warning()).isNotBlank();
        assertThat(repository.snapshot(ID)).contains(before);
        mvc.perform(get("/api/frontend/movies/" + id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Meu título fictício")));
        mvc.perform(get("/api/frontend/history")).andExpect(status().isOk());
        mvc.perform(post("/api/frontend/movies/" + id + "/rating").with(csrf()).contentType("application/x-www-form-urlencoded").param("score", "9,5").param("version", "0"))
                .andExpect(status().isOk());
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(95);
    }
    @Test void databaseRejectsDuplicateExternalIdentityAndBrokenReferences() {
        UUID a = local(); UUID b = local(); cache(); catalog.select(ID, a, true);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO movie_external_identity VALUES (?, 'WIKIDATA', 'MOVIE', ?)", b, ID))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO movie_external_identity VALUES (?, 'WIKIDATA', 'MOVIE', 'Q900004')", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void staleSourceRevisionCannotOverwriteNewerCachedData() {
        cache();
        Instant later = Instant.now().plusSeconds(10);
        var oldRevision = new Film(ID, "Revisão antiga", null, null, null, null, List.of(), List.of(), 6);
        repository.save(new Snapshot(oldRevision, later, later.plus(Duration.ofDays(1))));
        assertThat(repository.snapshot(ID).orElseThrow().film()).isEqualTo(FILM);
    }
    @Test void upgradesV3PreservingRawPersonalRecordsAndCanMigrateAgain() {
        String schema = "catalog_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url");
        String user = env.getRequiredProperty("spring.datasource.username");
        String password = env.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("3").load().migrate();
            UUID movie = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id, user_title) VALUES (?, 'Anterior fictício')", movie);
            jdbc.update("INSERT INTO " + schema + ".personal_rating(movie_id, score_tenths, version) VALUES (?, 0, 0)", movie);
            var before = jdbc.queryForMap("SELECT * FROM " + schema + ".movie WHERE id = ?", movie);
            var flyway = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(14);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForMap("SELECT * FROM " + schema + ".movie WHERE id = ?", movie)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT score_tenths FROM " + schema + ".personal_rating WHERE movie_id = ?", Integer.class, movie)).isZero();
            assertThat(jdbc.queryForObject("SELECT user_title FROM " + schema + ".movie_catalog_display WHERE id = ?", String.class, movie))
                    .isEqualTo("Anterior fictício");
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
}

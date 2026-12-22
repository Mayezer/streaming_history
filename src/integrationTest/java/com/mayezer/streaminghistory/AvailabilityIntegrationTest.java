package com.mayezer.streaminghistory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.mayezer.streaminghistory.availability.*;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"})
@AutoConfigureMockMvc
@Import(AvailabilityIntegrationTest.Configuration.class)
class AvailabilityIntegrationTest {
    @Autowired AvailabilityService service;
    @Autowired AvailabilityRepository repository;
    @Autowired CatalogRepository catalog;
    @Autowired JdbcTemplate jdbc;
    @Autowired Environment env;
    @Autowired MockMvc mvc;
    @Autowired Source source;
    @Autowired Identity identity;
    @Value("${local.server.port}") int port;
    static final String ID = "Q970001";

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean @Primary Source availabilitySource() { return new Source(); }
        @Bean @Primary Identity availabilityIdentity() { return new Identity(); }
    }
    static class Source extends StreamingAvailabilityClient {
        int requests;
        boolean fail;
        Source() { super(""); }
        @Override public boolean enabled() { return true; }
        @Override public Result lookup(String imdbId) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(imdbId).isEqualTo("tt1234567");
            requests++;
            if (fail) throw new HistoryProblem(503, "Fonte indisponível.");
            return new Result(imdbId, List.of(new Offer("Serviço fictício", Modality.RENT, null, "https://example.com/film", null)));
        }
    }
    static class Identity extends WikidataClient {
        int requests;
        @Override public Optional<String> imdbId(String id) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(id).isEqualTo(ID);
            requests++;
            return Optional.of("tt1234567");
        }
    }
    @BeforeEach void setup() {
        source.requests = identity.requests = 0;
        source.fail = false;
        Instant now = Instant.now();
        catalog.save(new CatalogData.Snapshot(new CatalogData.Film(ID, "Filme fictício", null, 2026, null, null, List.of(), List.of(), 1), now, now.plusSeconds(86400)));
    }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM watch_availability WHERE external_id = ?", ID);
        jdbc.update("DELETE FROM catalog_metadata WHERE external_id = ?", ID);
    }
    @Test void cachesOnlyNormalizedRegionalOffersAndDoesNotMutatePersonalOrRankingData() {
        var tables = List.of("movie", "viewing_event", "personal_rating", "recommendation_feedback", "candidate_pool", "catalog_metadata");
        var before = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList();
        var result = service.lookup(ID);
        assertThat(result.cache().result().offers()).extracting(Offer::modality).containsExactly(Modality.RENT);
        assertThat(result.stale()).isFalse();
        assertThat(repository.cached(List.of(ID)).get(ID)).isEqualTo(result.cache());
        var row = jdbc.queryForMap("SELECT country, source, document::text FROM watch_availability WHERE external_id = ?", ID);
        assertThat(row.get("country")).isEqualTo("BR");
        assertThat(row.get("source")).isEqualTo("MOVIE_OF_THE_NIGHT");
        assertThat(row.get("document").toString()).doesNotContain("overview", "rating", "image", "api-key");
        service.lookup(ID);
        service.local(ID);
        assertThat(source.requests).isOne();
        assertThat(identity.requests).isOne();
        assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList()).isEqualTo(before);
    }
    @Test void expiredCacheSurvivesFailureAndSuccessfulRetryRemovesFailureWithoutLosingData() {
        service.lookup(ID);
        jdbc.update("UPDATE watch_availability SET fetched_at = fetched_at - interval '2 days', expires_at = expires_at - interval '2 days', attempted_at = attempted_at - interval '2 days' WHERE external_id = ?", ID);
        Entry previous = service.local(ID).cache();
        source.fail = true;
        var failed = service.lookup(ID);
        assertThat(failed.stale()).isTrue();
        assertThat(failed.cache().result()).isEqualTo(previous.result());
        assertThat(failed.cache().fetchedAt()).isEqualTo(previous.fetchedAt());
        assertThat(failed.cache().errorCode()).isEqualTo("SOURCE_UNAVAILABLE");
        service.lookup(ID);
        assertThat(source.requests).isEqualTo(2);
        source.fail = false;
        jdbc.update("UPDATE watch_availability SET attempted_at = attempted_at - interval '2 minutes' WHERE external_id = ?", ID);
        assertThat(service.lookup(ID).cache().errorCode()).isNull();
        assertThat(service.local(ID).stale()).isFalse();
    }
    @Test void oldFailureCannotOverwriteNewSuccessAndDatabaseRejectsOtherRegionsOrInconsistentSnapshots() {
        var current = service.lookup(ID).cache();
        repository.save(ID, new Entry(null, null, null, current.attemptedAt().minusSeconds(10), "SOURCE_UNAVAILABLE"));
        assertThat(service.local(ID).cache()).isEqualTo(current);
        assertThatThrownBy(() -> jdbc.update("UPDATE watch_availability SET country = 'US' WHERE external_id = ?", ID)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE watch_availability SET expires_at = fetched_at WHERE external_id = ?", ID)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE watch_availability SET document = NULL WHERE external_id = ?", ID)).isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void realMvcFormsHaveCsrfAndSupportHtmlAndFragmentWithoutFetchingDuringGet() throws Exception {
        String path = "/recommendations/" + ID + "/availability";
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string(containsString("Disponibilidade ainda desconhecida")));
        assertThat(source.requests).isZero();
        mvc.perform(post(path)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf()).header("X-Availability-Fragment", "true"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Serviço fictício — Aluguel")))
                .andExpect(content().string(containsString("Streaming Availability API by Movie of the Night")));
        mvc.perform(post(path).with(csrf())).andExpect(status().isOk()).andExpect(content().string(containsString("Voltar às recomendações")));
        assertThat(source.requests).isOne();
    }
    @Test void v7UpgradePreservesEarlierTablesAndCreatesAnEmptyCache() {
        String schema = "availability_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url"), user = env.getRequiredProperty("spring.datasource.username"), password = env.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("7").load().migrate();
            UUID movie = UUID.randomUUID(), event = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id,user_title) VALUES (?, 'Anterior fictício')", movie);
            jdbc.update("INSERT INTO " + schema + ".personal_rating(movie_id,score_tenths,version) VALUES (?,0,0)", movie);
            jdbc.update("INSERT INTO " + schema + ".viewing_event(id,movie_id,observed_date,time_precision,completion,origin) VALUES (?,?,'2026-12-01','DATE','UNKNOWN','MANUAL')", event, movie);
            jdbc.update("INSERT INTO " + schema + ".recommendation_feedback(movie_id,kind,version) VALUES (?,'NOT_INTERESTED',0)", movie);
            var tables = List.of("movie", "personal_rating", "viewing_event", "recommendation_feedback");
            var before = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList();
            var current = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("8").load();
            assertThat(current.migrate().migrationsExecuted).isOne();
            assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + schema + "." + table)).toList()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".watch_availability", Integer.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    @Test void realHttpPostUsesSessionCsrfAndPreservesTheLocalRecommendationPage() throws Exception {
        var http = java.net.http.HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build();
        var uri = java.net.URI.create("http://127.0.0.1:" + port + "/recommendations/" + ID + "/availability");
        var get = http.send(java.net.http.HttpRequest.newBuilder(uri).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(get.statusCode()).isEqualTo(200);
        var token = java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(get.body());
        assertThat(token.find()).isTrue();
        var post = http.send(java.net.http.HttpRequest.newBuilder(uri).header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-Availability-Fragment", "true")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("_csrf=" + java.net.URLEncoder.encode(token.group(1), java.nio.charset.StandardCharsets.UTF_8))).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(post.statusCode()).isEqualTo(200);
        assertThat(post.body()).contains("Serviço fictício — Aluguel", "Onde assistir no Brasil").doesNotContain("<main>");
        var recommendations = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/recommendations")).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(recommendations.statusCode()).isEqualTo(200);
        assertThat(source.requests).isOne();
    }
}

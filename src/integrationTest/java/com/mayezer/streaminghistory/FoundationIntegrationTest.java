package com.mayezer.streaminghistory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"
})
class FoundationIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired Environment environment;
    @Value("${local.server.port}") int port;

    @Test
    void migratesAnEmptyDatabaseAndRepeatedMigrationIsANoOp() {
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("15");
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Long.class))
                .isEqualTo(15L);
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'movie'", String.class))
                .containsExactlyInAnyOrder("id", "user_title", "user_year", "created_at", "updated_at", "version");
    }

    @Test
    @Transactional
    void keepsLocalIdentitiesIndependentOfTitleAndPreservesUnknownYear() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO movie (id, user_title) VALUES (?, ?)", first, "Filme fictício");
        jdbc.update("INSERT INTO movie (id, user_title) VALUES (?, ?)", second, "Filme fictício");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie WHERE id IN (?, ?)", Long.class, first, second))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT user_year IS NULL AND version = 0 FROM movie WHERE id = ?", Boolean.class, first))
                .isTrue();
    }

    @Test
    @Transactional
    void databaseRejectsANegativeVersion() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO movie (id, version) VALUES (?, -1)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void servesThePageOnLoopbackWithoutStreamingCredentials() throws Exception {
        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"))
                    .timeout(Duration.ofSeconds(5)).build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(302);
            assertThat(response.headers().firstValue("Location")).contains("/app/");
            var shell = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/app/")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(shell.statusCode()).isEqualTo(200);
            assertThat(shell.body()).contains("Streaming History", "pt-BR", "<app-root>").doesNotContain("clássica");
        }
    }

    @Test
    void unknownRoutesReturnSafePortugueseJsonWithCurrentInterfaceRecovery() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/missing-page"))
                    .header("Accept", "text/html").timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(response.body()).contains("Página não encontrada", "\"url\":\"/app/\"", "\"reference\"")
                    .doesNotContain("Whitelabel", "Exception", "missing-page", "java.lang", "DB_PASSWORD");
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        }
    }

}

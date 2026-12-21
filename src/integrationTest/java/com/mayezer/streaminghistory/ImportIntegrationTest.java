package com.mayezer.streaminghistory;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.imports.*;
import static com.mayezer.streaminghistory.imports.ImportData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"})
@AutoConfigureMockMvc
class ImportIntegrationTest {
    @Autowired ImportService service;
    @Autowired ImportRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired Environment env;
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager transactions;
    @Value("${local.server.port}") int port;
    final String scope = "test-" + UUID.randomUUID();

    static MockMultipartFile file(String csv) {
        return new MockMultipartFile("file", "fictional.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
    }
    MockMultipartFile fixture() throws Exception {
        return new MockMultipartFile("file", getClass().getResourceAsStream("/imports/netflix-viewing-history.csv"));
    }
    UUID upload(MockMultipartFile file) { return service.upload("NETFLIX", NetflixCsvParser.FORMAT, scope, true, file); }
    long batches() { return jdbc.queryForObject("SELECT count(*) FROM import_batch WHERE source_scope = ?", Long.class, scope); }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM import_item WHERE batch_id IN (SELECT id FROM import_batch WHERE source_scope IN (?, ?))", scope, scope + "-other");
        jdbc.update("DELETE FROM import_batch WHERE source_scope IN (?, ?)", scope, scope + "-other");
        jdbc.update("DELETE FROM import_scope WHERE code IN (?, ?)", scope, scope + "-other");
    }

    @Test void mixedFixturePersistsAllRecordsPrecisionAndSummaryWithoutCreatingConsumption() throws Exception {
        var before = jdbc.queryForMap("SELECT (SELECT count(*) FROM movie) AS movies, (SELECT count(*) FROM viewing_event) AS events, (SELECT count(*) FROM personal_rating) AS ratings");
        UUID id = upload(fixture());
        var report = service.report(id, 0);
        assertThat(report.batch().total()).isEqualTo(10);
        assertThat(report.batch().waiting()).isEqualTo(7);
        assertThat(report.batch().rejected()).isEqualTo(3);
        assertThat(report.batch().waiting() + report.batch().rejected()).isEqualTo(report.batch().total());
        assertThat(report.items()).hasSize(10);
        assertThat(report.items().get(0).originalTitle()).isEqualTo(report.items().get(4).originalTitle());
        assertThat(report.items().get(6).originalTitle()).startsWith("  ").endsWith("  ");
        assertThat(report.items().get(9).observedDate()).isEqualTo(LocalDate.of(2069, 1, 1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM import_item WHERE batch_id = ? AND time_precision = 'DATE' AND completion = 'UNKNOWN'", Long.class, id)).isEqualTo(10);
        assertThat(jdbc.queryForMap("SELECT (SELECT count(*) FROM movie) AS movies, (SELECT count(*) FROM viewing_event) AS events, (SELECT count(*) FROM personal_rating) AS ratings")).isEqualTo(before);
        mvc.perform(get("/imports/" + id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Título vazio")))
                .andExpect(content().string(containsString("conclusão desconhecida")));
        assertThat(repository.batches(0).items()).extracting(Batch::id).contains(id);
    }

    @Test void sameBytesReturnCompleteExistingBatchButOtherProfileAndChangedBytesStaySeparate() throws Exception {
        UUID first = upload(fixture());
        assertThat(service.upload("NETFLIX", NetflixCsvParser.FORMAT, scope, false, fixture())).isEqualTo(first);
        assertThat(service.upload("NETFLIX", NetflixCsvParser.FORMAT, scope + "-other", true, fixture())).isNotEqualTo(first);
        UUID changed = upload(file("Title,Date\nA,1/1/26\nA,1/1/26"));
        assertThat(changed).isNotEqualTo(first);
        assertThat(service.report(changed, 0).items()).hasSize(2);
        assertThat(batches()).isEqualTo(2);
    }

    @Test void newProfileRequiresConfirmationAndGlobalFailureLeavesNoProfileOrBatch() {
        var valid = file("Title,Date\nA,1/1/26");
        assertThatThrownBy(() -> service.upload("NETFLIX", NetflixCsvParser.FORMAT, scope, false, valid)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> upload(file("Title,Date\nA,1/1/26\n\"broken"))).isInstanceOf(HistoryProblem.class);
        assertThat(batches()).isZero();
        assertThat(repository.scopes()).doesNotContain(scope);
    }

    @Test void concurrentIdenticalUploadsReturnOneCommittedCompleteBatch() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<UUID> action = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Início não liberado");
                return upload(fixture());
            };
            var a = executor.submit(action); var b = executor.submit(action);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            UUID first = a.get(20, TimeUnit.SECONDS);
            assertThat(b.get(20, TimeUnit.SECONDS)).isEqualTo(first);
            assertThat(service.report(first, 0).batch().total()).isEqualTo(10);
            assertThat(batches()).isOne();
        }
    }

    @Test void failureInLaterJdbcChunkRollsBackProfileBatchAndPreviouslyInsertedItems() {
        var items = new java.util.ArrayList<Item>();
        for (int row = 2; row <= 501; row++) items.add(new Item(row, "A", "A", "1/1/26", LocalDate.of(2026, 1, 1), State.WAITING, null));
        items.add(items.getFirst());
        assertThatThrownBy(() -> repository.save(scope, true, "a".repeat(64), items)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(batches()).isZero();
        assertThat(repository.scopes()).doesNotContain(scope);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM import_item i LEFT JOIN import_batch b ON b.id = i.batch_id WHERE b.id IS NULL", Long.class)).isZero();
        UUID retry = upload(file("Title,Date\nA,1/1/26"));
        assertThat(service.report(retry, 0).batch().total()).isOne();
    }

    @Test void rollbackBeforePublicationAndRetryAfterCommitAreSafe() throws Exception {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            upload(file("Title,Date\nA,1/1/26"));
            throw new IllegalStateException("Interrupção fictícia antes do commit");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(batches()).isZero();
        UUID committed = upload(fixture());
        assertThat(upload(fixture())).isEqualTo(committed);
        assertThat(service.report(committed, 0).items()).hasSize(10);
    }

    @Test void reportPagesHaveStableRecordNumbersAndCountersCoverTheWholeBatch() throws Exception {
        UUID id = upload(file("Title,Date\n" + "A,1/1/26\n".repeat(26) + " ,bad\n"));
        var first = service.report(id, 0); var second = service.report(id, 1);
        assertThat(first.items()).hasSize(25);
        assertThat(first.hasNext()).isTrue();
        assertThat(second.items()).extracting(Item::rowNumber).containsExactly(27, 28);
        assertThat(second.batch().total()).isEqualTo(27);
        assertThat(second.batch().rejected()).isOne();
        assertThat(second.hasNext()).isFalse();
        mvc.perform(get("/imports/" + id).param("page", "1")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Data inválida")));
        mvc.perform(multipart("/imports").file(file("Title,Date\nA,1/1/26")).with(csrf())
                .param("source", "NETFLIX").param("format", NetflixCsvParser.FORMAT).param("scope", scope))
                .andExpect(status().isSeeOther());
    }

    @Test void upgradesV4PreservingPersonalDataAndExternalIdentityThenRerunsWithoutChanges() {
        String schema = "import_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url");
        String user = env.getRequiredProperty("spring.datasource.username");
        String password = env.getRequiredProperty("spring.datasource.password");
        UUID movie = UUID.randomUUID(); UUID event = UUID.randomUUID();
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("4").load().migrate();
            jdbc.update("INSERT INTO " + schema + ".movie(id, user_title) VALUES (?, 'Anterior fictício')", movie);
            jdbc.update("INSERT INTO " + schema + ".personal_rating(movie_id, score_tenths, version) VALUES (?, 0, 0)", movie);
            jdbc.update("INSERT INTO " + schema + ".viewing_event(id, movie_id, observed_date, time_precision, completion, origin) VALUES (?, ?, '2026-12-01', 'DATE', 'UNKNOWN', 'MANUAL')", event, movie);
            jdbc.update("INSERT INTO " + schema + ".movie_external_identity VALUES (?, 'WIKIDATA', 'MOVIE', 'Q900001')", movie);
            var tables = List.of("movie", "personal_rating", "viewing_event", "movie_external_identity");
            var before = tables.stream().map(t -> jdbc.queryForList("SELECT * FROM " + schema + "." + t)).toList();
            var current = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(current.migrate().migrationsExecuted).isEqualTo(3);
            assertThat(current.validateWithResult().validationSuccessful).isTrue();
            assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(tables.stream().map(t -> jdbc.queryForList("SELECT * FROM " + schema + "." + t)).toList()).isEqualTo(before);
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    @Test void realHttpMultipartUsesRenderedCsrfActionAndEnforcesContainerSizeLimit() throws Exception {
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(5)).build()) {
            String base = "http://127.0.0.1:" + port;
            var page = client.send(HttpRequest.newBuilder(URI.create(base + "/imports")).timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
            var action = Pattern.compile("action=\"([^\"]+)\"").matcher(page.body());
            assertThat(action.find()).isTrue();
            URI target = URI.create(base + action.group(1).replace("&amp;", "&"));
            String small = multipartBody("Title,Date\nA,1/2/26");
            assertThat(send(client, URI.create(base + "/imports"), small).statusCode()).isEqualTo(403);
            var response = send(client, target, small);
            assertThat(response.statusCode()).isEqualTo(303);
            var location = response.headers().firstValue("Location").orElseThrow();
            UUID id = UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
            assertThat(service.report(id, 0).items().getFirst().observedDate()).isEqualTo(LocalDate.of(2026, 1, 2));
            var large = send(client, target, multipartBody("x".repeat(NetflixCsvParser.MAX_BYTES + 1)));
            assertThat(large.statusCode()).isEqualTo(413);
            assertThat(large.body()).contains("10 MiB").doesNotContain("Exception", "fictional.csv");
            assertThat(batches()).isOne();
        }
    }

    private String multipartBody(String content) {
        String boundary = "--fictional-boundary";
        var body = new StringBuilder();
        for (var entry : java.util.Map.of("source", "NETFLIX", "format", NetflixCsvParser.FORMAT, "scope", scope, "confirmNewScope", "true").entrySet())
            body.append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(entry.getKey()).append("\"\r\n\r\n").append(entry.getValue()).append("\r\n");
        return body.append(boundary).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"fictional.csv\"\r\nContent-Type: text/csv\r\n\r\n")
                .append(content).append("\r\n").append(boundary).append("--\r\n").toString();
    }
    private static HttpResponse<String> send(HttpClient client, URI target, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(30))
                .header("Accept", "text/html")
                .header("Content-Type", "multipart/form-data; boundary=fictional-boundary")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

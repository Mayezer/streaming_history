package com.mayezer.streaminghistory.portability;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.imports.*;
import static com.mayezer.streaminghistory.portability.PortableData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class DataIntegrationTest {
    @Autowired DataService service;
    @Autowired ImportService imports;
    @Autowired ReconciliationService reconciliation;
    @Autowired CatalogRepository catalog;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean JdbcTemplate jdbc;
    @Value("${local.server.port}") int port;
    static final UUID MOVIE = UUID.fromString("10000000-0000-0000-0000-000000000001");
    static final String SCOPE = "fictional-m4";
    static final byte[] CSV = "Title,Date\nFilme fictício,1/2/26\nFilme suprimido,1/3/26\nPendente,1/4/26\n ,bad\n".getBytes(StandardCharsets.UTF_8);

    @BeforeEach @AfterEach void clean() {
        reset(jdbc);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE " + String.join(", ", DataService.ALL_TABLES) + " CASCADE");
        jdbc.update("INSERT INTO recommendation_learning(singleton, enabled) VALUES (true, false)");
    }
    MockMultipartFile csv(byte[] raw) { return new MockMultipartFile("file", "fictional.csv", "text/csv", raw); }
    UUID upload(byte[] raw) { return imports.upload("NETFLIX", NetflixCsvParser.FORMAT, SCOPE, true, csv(raw)); }
    ImportData.Item item(UUID batch, int row) { return imports.report(batch, 0).items().stream().filter(i -> i.rowNumber() == row).findFirst().orElseThrow(); }
    void metadata() {
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        catalog.save(new Snapshot(new Film("Q990001", "Filme CC0 fictício", null, 2026, null, null,
                List.of(new Named("Q10", "Gênero fictício")), List.of(), 1), now, now.plusSeconds(86400)));
    }
    UUID seed() {
        jdbc.update("INSERT INTO movie(id, user_title, version) VALUES (?, 'Título pessoal fictício', 20)", MOVIE);
        metadata();
        jdbc.update("INSERT INTO movie_external_identity VALUES (?, 'WIKIDATA', 'MOVIE', 'Q990001')", MOVIE);
        jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, 0, 19)", MOVIE);
        jdbc.update("INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES (?, 'NOT_INTERESTED', 20)", MOVIE);
        jdbc.update("INSERT INTO recommendation_interest(id, strategy, external_id, score) VALUES (?, 'content-v1', 'Q990001', 0.5)", UUID.randomUUID());
        UUID platform = UUID.randomUUID();
        jdbc.update("INSERT INTO platform VALUES (?, 'ficticia', 'Plataforma fictícia')", platform);
        for (String precision : List.of("UNKNOWN", "DATE", "LOCAL_TIME", "INSTANT")) {
            UUID event = UUID.randomUUID(), command = UUID.randomUUID();
            jdbc.update("INSERT INTO viewing_command VALUES (?, ?, ?)", command, event, MOVIE);
            jdbc.update("""
                INSERT INTO viewing_event(id, command_id, movie_id, observed_date, local_time, utc_offset_minutes, zone_id,
                    occurred_at, time_precision, platform_id, completion, origin, version)
                VALUES (?, ?, ?, ?::date, ?::time, ?, ?, ?::timestamptz, ?, ?, 'UNKNOWN', 'MANUAL', 7)
                """, event, command, MOVIE, precision.equals("UNKNOWN") ? null : "2026-01-02",
                    Set.of("LOCAL_TIME", "INSTANT").contains(precision) ? "10:30:00" : null,
                    precision.equals("INSTANT") ? -180 : null,
                    precision.equals("INSTANT") ? "America/Sao_Paulo" : null,
                    precision.equals("INSTANT") ? "2026-01-02T13:30:00Z" : null, precision, platform);
        }
        // O comando de uma sessão excluída também precisa sobreviver à recuperação.
        jdbc.update("INSERT INTO viewing_command VALUES (?, ?, ?)", UUID.randomUUID(), UUID.randomUUID(), MOVIE);
        UUID batch = upload(CSV);
        for (int row : List.of(2, 3)) {
            var item = item(batch, row);
            reconciliation.decide(batch, item.id(), new ImportData.Decision(item.version(), ImportData.Action.NEW,
                    MOVIE, null, null, null, null, null, true, null, null, null, null));
        }
        UUID suppressedEvent = jdbc.queryForObject("SELECT viewing_event_id FROM source_record WHERE id = ?", UUID.class, item(batch, 3).sourceRecordId());
        jdbc.update("DELETE FROM viewing_event WHERE id = ?", suppressedEvent);
        jdbc.update("UPDATE import_batch SET state = 'PROCESSING' WHERE id = ?", batch);
        return batch;
    }
    ObjectNode snapshot() { return read(service.export()); }

    @Test void roundTripPreservesPersonalCollectionsAndLedgerAndResumesWithoutResurrection() {
        UUID batch = seed(); byte[] bytes = service.export(); var expected = read(bytes);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).doesNotContain("watch_availability", "recommendation_model", "recommendation_learning", "DB_PASSWORD");
        assertThat(expected.path("data").path("personal_rating").get(0).path("score_tenths").asInt()).isZero();
        clean(); service.restore(bytes);
        ((ObjectNode) expected.path("data").path("import_batch").get(0)).put("state", "INTERRUPTED");
        assertThat(snapshot().path("data")).isEqualTo(expected.path("data"));
        assertThat(upload(CSV)).isEqualTo(batch);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM source_record WHERE suppressed", Integer.class)).isOne();
        reconciliation.begin(batch);
        while (reconciliation.processNext(batch)) { }
        assertThat(item(batch, 4).state()).isEqualTo(ImportData.State.PENDING_MATCH);
        assertThat(item(batch, 3).state()).isEqualTo(ImportData.State.ADDED);
        byte[] changed = new String(CSV, StandardCharsets.UTF_8).replace("Pendente", "Novo pendente").getBytes(StandardCharsets.UTF_8);
        UUID again = upload(changed); reconciliation.begin(again);
        while (reconciliation.processNext(again)) { }
        var suppressed = reconciliation.review(again, item(again, 3).id(), null, 0, 0).receipts().items();
        assertThat(suppressed).singleElement().satisfies(r -> assertThat(r.receipt().suppressed()).isTrue());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Integer.class)).isEqualTo(5);
    }

    @Test void exportOnlyIncludesAssociatedCc0MetadataAndDoesNotWriteOrCallExternalSources() {
        seed(); var before = DataService.ALL_TABLES.stream().map(t -> jdbc.queryForList("SELECT * FROM " + t)).toList();
        jdbc.update("INSERT INTO catalog_metadata SELECT provider, 'Q990002', jsonb_set(document, '{id}', '\"Q990002\"'), fetched_at, expires_at, schema_version FROM catalog_metadata LIMIT 1");
        var root = snapshot();
        assertThat(root.path("data").path("catalog_metadata").size()).isOne();
        jdbc.update("DELETE FROM catalog_metadata WHERE external_id = 'Q990002'");
        assertThat(DataService.ALL_TABLES.stream().map(t -> jdbc.queryForList("SELECT * FROM " + t)).toList()).isEqualTo(before);
    }

    @Test void allDomainTablesAreCoveredByTheRestoreEmptyCheck() {
        assertThat(jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history' ORDER BY tablename", String.class))
                .isEqualTo(DataService.ALL_TABLES);
    }

    @Test void occupiedPersonalDataCacheModelAndEnabledLearningAreRefusedWithoutChanges() {
        seed(); byte[] raw = service.export();
        assertThatThrownBy(() -> service.restore(raw)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(409));
        for (String sql : List.of(
                "INSERT INTO platform VALUES ('10000000-0000-0000-0000-000000000002', 'f', 'Fictícia')",
                "INSERT INTO import_scope VALUES ('NETFLIX', 'cache')",
                "INSERT INTO candidate_refresh(singleton, attempted_at) VALUES (true, now())",
                "INSERT INTO recommendation_model(singleton, artifact, sha256) VALUES (true, '\\x01', repeat('0', 64))",
                "UPDATE recommendation_learning SET enabled = true")) {
            clean(); jdbc.update(sql);
            assertThatThrownBy(() -> service.restore(raw)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(409));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
        }
        clean(); metadata();
        assertThatThrownBy(() -> service.restore(raw)).isInstanceOf(HistoryProblem.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_metadata", Integer.class)).isOne();
    }

    @Test void databaseFailureAfterEarlierInsertsRollsEverythingBack() {
        seed(); byte[] raw = service.export(); clean();
        doAnswer(invocation -> { invocation.callRealMethod(); throw new DataIntegrityViolationException("FICTIONAL_FAILURE"); })
                .when(jdbc).update(startsWith("INSERT INTO recommendation_interest"), any(Object[].class));
        assertThatThrownBy(() -> service.restore(raw)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(422));
        reset(jdbc);
        assertThat(snapshot().path("counts").properties()).allSatisfy(e -> assertThat(e.getValue().asInt()).isZero());
    }

    @Test void invalidReferenceTemporalDataStateCountsAndUniquenessFailBeforeWriting() {
        seed(); var root = snapshot(); clean();
        var changes = List.<java.util.function.Consumer<ObjectNode>>of(
            r -> ((ObjectNode) r.path("data").path("viewing_event").get(0)).put("movie_id", UUID.randomUUID().toString()),
            r -> ((ObjectNode) r.path("data").path("import_batch").get(0)).put("state", "UNKNOWN"),
            r -> ((ObjectNode) r.path("data").path("source_record").get(0)).put("suppressed", !r.path("data").path("source_record").get(0).path("suppressed").asBoolean()),
            r -> ((ObjectNode) r.path("data").path("viewing_event").get(0)).put("time_precision", "UNKNOWN"),
            r -> ((ObjectNode) r.path("counts")).put("movie", 22));
        // Escolher explicitamente um evento com data conhecida, independentemente da ordem UUID.
        for (var change : changes) {
            var bad = root.deepCopy();
            if (changes.indexOf(change) == 3) {
                for (var event : bad.path("data").path("viewing_event")) if (!event.path("observed_date").isNull()) {
                    ((ObjectNode) event).put("time_precision", "UNKNOWN"); break;
                }
            } else change.accept(bad);
            assertThatThrownBy(() -> service.restore(JSON.writeValueAsBytes(bad))).isInstanceOf(HistoryProblem.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
        }
    }

    @Test void restoreRejectsAnActiveWriterAndConcurrentRestoreSeesCommittedOccupiedDestination() throws Exception {
        seed(); byte[] raw = service.export(); clean();
        var held = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var writer = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
                jdbc.update("INSERT INTO movie(id, user_title) VALUES (?, 'Escrita fictícia')", UUID.randomUUID()); held.countDown();
                try { assertThat(release.await(10, TimeUnit.SECONDS)).isTrue(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            try { assertThatThrownBy(() -> service.restore(raw)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(409)); }
            finally { release.countDown(); }
            writer.get(10, TimeUnit.SECONDS);
        }
        clean(); service.restore(raw);
        assertThatThrownBy(() -> service.restore(raw)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(409));
    }

    @Test void nativeRestoreLocksBlockExistingWritersUntilCommit() throws Exception {
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var restore = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
                jdbc.execute(DataService.RESTORE_LOCK); locked.countDown();
                try { assertThat(release.await(10, TimeUnit.SECONDS)).isTrue(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var writer = executor.submit(() -> jdbc.update("INSERT INTO movie(id, user_title) VALUES (?, 'Escrita bloqueada fictícia')", UUID.randomUUID()));
            try { assertThatThrownBy(() -> writer.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class); }
            finally { release.countDown(); }
            restore.get(10, TimeUnit.SECONDS); assertThat(writer.get(10, TimeUnit.SECONDS)).isOne();
        }
    }

    @Test void exportUsesASingleReadOnlyRepeatableSnapshotAcrossConcurrentCommits() throws Exception {
        seed(); var before = snapshot();
        try (var executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                executor.submit(() -> jdbc.update("UPDATE personal_rating SET score_tenths = 100 WHERE movie_id = ?", MOVIE)).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).doCallRealMethod().when(jdbc).query(contains("FROM platform ORDER BY"), any(RowCallbackHandler.class));
            assertThat(snapshot().path("data")).isEqualTo(before.path("data"));
            assertThat(snapshot().path("data").path("personal_rating").get(0).path("score_tenths").asInt()).isEqualTo(100);
        }
    }

    @Test void realHttpDownloadValidateAndConfirmUseRenderedCsrfAndRemainOffline() throws Exception {
        seed();
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            String base = "http://127.0.0.1:" + port;
            var download = client.send(HttpRequest.newBuilder(URI.create(base + "/data/export")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(download.statusCode()).isEqualTo(200); assertThat(download.headers().firstValue("Cache-Control")).hasValue("no-store");
            clean();
            var page = client.send(HttpRequest.newBuilder(URI.create(base + "/data")).GET().build(), HttpResponse.BodyHandlers.ofString());
            var action = Pattern.compile("action=\"([^\"]+)\"").matcher(page.body()); assertThat(action.find()).isTrue();
            String multipart = "--fixture\r\nContent-Disposition: form-data; name=\"file\"; filename=\"private.json\"\r\nContent-Type: application/json\r\n\r\n" + download.body() + "\r\n--fixture--\r\n";
            var preview = client.send(HttpRequest.newBuilder(URI.create(base + action.group(1).replace("&amp;", "&")))
                    .header("Content-Type", "multipart/form-data; boundary=fixture").POST(HttpRequest.BodyPublishers.ofString(multipart)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(preview.statusCode()).isEqualTo(200); assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
            var csrf = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(preview.body()); assertThat(csrf.find()).isTrue();
            String body = "confirmed=true&hash=" + sha256(download.body().getBytes(StandardCharsets.UTF_8)) + "&_csrf=" + URLEncoder.encode(csrf.group(1), StandardCharsets.UTF_8);
            var confirmed = client.send(HttpRequest.newBuilder(URI.create(base + "/data/restore/confirm"))
                    .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(confirmed.statusCode()).isEqualTo(200); assertThat(confirmed.body()).contains("Restauração concluída");
            var history = client.send(HttpRequest.newBuilder(URI.create(base + "/history")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(history.statusCode()).isEqualTo(200); assertThat(history.body()).contains("Título pessoal fictício");
        }
    }
    HttpResponse<String> angularGet(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/frontend/data" + path)).build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> angularPost(HttpClient client, String path, String token, String body, boolean multipart) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/frontend/data" + path))
            .header("X-CSRF-TOKEN", token).header("Content-Type", multipart ? "multipart/form-data; boundary=fixture" : "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    String angularPreview(HttpClient client, String token, byte[] raw) throws Exception {
        String multipart = "--fixture\r\nContent-Disposition: form-data; name=\"file\"; filename=\"private.json\"\r\nContent-Type: application/json\r\n\r\n" + new String(raw, StandardCharsets.UTF_8) + "\r\n--fixture--\r\n";
        var preview = angularPost(client, "/restore/validate", token, multipart, true);
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.body()).doesNotContain("source_fingerprint", "file_sha256", "user_title", "score_tenths");
        return JSON.readTree(preview.body()).path("preview").path("token").asText();
    }
    @Test void angularRealHttpExportPreviewAndRestorePreserveAllCollectionsAndSuppressedOrigins() throws Exception {
        seed(); var original = snapshot();
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            var exported = angularGet(client, "/export"); assertThat(exported.statusCode()).isEqualTo(200);
            assertThat(exported.headers().firstValue("Content-Disposition").orElse("")).contains("attachment;");
            assertThat(JSON.readTree(exported.body()).path("data")).isEqualTo(original.path("data"));
            clean(); var form = angularGet(client, ""); String token = JSON.readTree(form.body()).path("csrf").path("token").asText();
            String preview = angularPreview(client, token, exported.body().getBytes(StandardCharsets.UTF_8));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
            assertThat(angularPost(client, "/restore/confirm", token, "previewToken=" + preview, false).statusCode()).isEqualTo(422);
            var restored = angularPost(client, "/restore/confirm", token, "confirmed=true&previewToken=" + preview, false);
            assertThat(restored.statusCode()).isEqualTo(200);
            ((ObjectNode) original.path("data").path("import_batch").get(0)).put("state", "INTERRUPTED");
            assertThat(snapshot().path("data")).isEqualTo(original.path("data"));
            assertThat(jdbc.queryForObject("SELECT enabled FROM recommendation_learning", Boolean.class)).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM recommendation_model", Integer.class)).isZero();
            assertThat(angularPost(client, "/restore/confirm", token, "confirmed=true&previewToken=" + preview, false).statusCode()).isEqualTo(409);
        }
    }
    @Test void angularRestoreRechecksDestinationAfterPreviewAndKeepsExistingDatabaseUntouched() throws Exception {
        seed(); byte[] raw = service.export(); clean();
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            var form = angularGet(client, ""); String token = JSON.readTree(form.body()).path("csrf").path("token").asText();
            String preview = angularPreview(client, token, raw);
            jdbc.update("UPDATE recommendation_learning SET enabled = true");
            var response = angularPost(client, "/restore/confirm", token, "confirmed=true&previewToken=" + preview, false);
            assertThat(response.statusCode()).isEqualTo(409); assertThat(response.body()).contains("destino não está vazio");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT enabled FROM recommendation_learning", Boolean.class)).isTrue();
        }
    }

}

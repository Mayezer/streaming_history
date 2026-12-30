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
        jdbc.update("INSERT INTO recommendation_preference(singleton, profile) VALUES (true, ?::jsonb)", JSON.writeValueAsString(com.mayezer.streaminghistory.recommendations.GenreProfile.INITIAL));
    }
    MockMultipartFile csv(byte[] raw) { return new MockMultipartFile("file", "fictional.csv", "text/csv", raw); }
    UUID upload(byte[] raw) { return imports.upload("NETFLIX", NetflixCsvParser.FORMAT, SCOPE, true, csv(raw)); }
    ImportData.Item item(UUID batch, int row) { return imports.report(batch, 0).items().stream().filter(i -> i.rowNumber() == row).findFirst().orElseThrow(); }
    void metadata() {
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        catalog.save(new Snapshot(new Film("Q990001", "Filme CC0 fictício", null, 2026, null, null,
                List.of(new Named("Q10", "Gênero fictício")), List.of(), 1, new ProductionCountries(List.of("Q155"), true)), now, now.plusSeconds(86400)));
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

    private byte[] legacyArchive() {
        var root = snapshot();
        root.remove("scope");
        root.put("format", LEGACY_FORMAT).put("schema_version", 12);
        root.remove("preferences");
        for (var table : TABLES) {
            var rows = root.withObject("data").putArray(table.name());
            jdbc.query("SELECT row_to_json(t)::text FROM " + table.name() + " t",
                    (RowCallbackHandler) rs -> rows.add(JSON.readTree(rs.getString(1))));
            root.withObject("counts").put(table.name(), rows.size());
        }
        ((ObjectNode) root.at("/data/catalog_metadata/0/document")).remove("productionCountries");
        return JSON.writeValueAsBytes(root);
    }

    @Test void legacyRestorePreservesLedgerAndResumesWithoutResurrectionButCannotBypassCountryChecks() {
        UUID batch = seed(); byte[] bytes = legacyArchive(); var expected = read(bytes);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).doesNotContain("watch_availability", "recommendation_model", "recommendation_learning", "DB_PASSWORD");
        assertThat(expected.path("data").path("personal_rating").get(0).path("score_tenths").asInt()).isZero();
        clean(); service.restore(bytes);
        assertThat(jdbc.queryForObject("SELECT state FROM import_batch", String.class)).isEqualTo("INTERRUPTED");
        assertThat(snapshot().at("/scope/pending").asInt()).isOne();
        assertThat(snapshot().at("/data/movie").size()).isZero();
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

    @Test void bothSchemasRestoreInterestsWithoutRewritingHistoricalStrategies() {
        seed();
        var old = snapshot().put("schema_version", 12);
        old.remove("preferences");
        clean();
        service.restore(JSON.writeValueAsBytes(old));
        for (String strategy : List.of("content-v2", "content-v3", "ridge-v3-0123456789abcdef", "ridge-v4-0123456789abcdef", "ridge-v5-0123456789abcdef", "ridge-v6-0123456789abcdef")) {
            jdbc.update("INSERT INTO recommendation_interest(id,strategy,external_id,score) VALUES (?,?,'Q990001',0.4)",
                    UUID.randomUUID(), strategy);
        }
        var archive = snapshot();
        assertThat(archive.at("/schema_version").asInt()).isEqualTo(14);
        assertThat(archive.at("/counts/recommendation_interest").asInt()).isEqualTo(7);
        clean();
        service.restore(JSON.writeValueAsBytes(archive));
        assertThat(snapshot().path("data")).isEqualTo(archive.path("data"));
    }

    @Test void portablePreferencesRestoreAtomicallyAndOlderSchemasKeepTheInitialProfile() {
        var preferences = new com.mayezer.streaminghistory.recommendations.GenrePreferenceService(jdbc);
        seed(); preferences.save(List.of("Q157443"), 0L);
        byte[] archive = service.export();
        assertThat(read(archive).at("/preferences/genres/0").asText()).isEqualTo("Q157443");
        clean(); service.restore(archive);
        assertThat(preferences.profile().genres()).containsExactly("Q157443");
        assertThatThrownBy(() -> service.restore(archive)).isInstanceOfSatisfying(HistoryProblem.class,
                problem -> assertThat(problem.status()).isEqualTo(409));
        for (int schema : List.of(12, 13)) {
            var older = read(archive).put("schema_version", schema); older.remove("preferences");
            clean(); service.restore(JSON.writeValueAsBytes(older));
            assertThat(preferences.profile()).isEqualTo(com.mayezer.streaminghistory.recommendations.GenreProfile.INITIAL);
        }
    }

    @Test void mixedBatchesKeepOnlyActivePermittedLinksAndRestoreWithoutPrivateContext() {
        UUID batch = seed();
        UUID excluded = UUID.randomUUID(), unlinked = UUID.randomUUID();
        jdbc.update("INSERT INTO movie(id,user_title) VALUES (?, 'EXCLUDED_TITLE'), (?, 'PENDING_TITLE')", excluded, unlinked);
        jdbc.update("""
                INSERT INTO catalog_metadata
                SELECT provider, 'Q990002', document || '{"id":"Q990002","title":"EXCLUDED_CATALOG",
                    "productionCountries":{"ids":["Q155","Q668"],"complete":true}}', fetched_at, expires_at, schema_version
                FROM catalog_metadata""");
        jdbc.update("INSERT INTO movie_external_identity VALUES (?, 'WIKIDATA', 'MOVIE', 'Q990002')", excluded);
        jdbc.update("INSERT INTO recommendation_interest(id,strategy,external_id,score) VALUES (?, 'content-v1','Q990002',0.7)", UUID.randomUUID());
        jdbc.update("INSERT INTO personal_rating(movie_id,score_tenths,version) VALUES (?,100,0)", excluded);
        jdbc.update("INSERT INTO recommendation_feedback(movie_id,kind,version) VALUES (?,'NOT_INTERESTED',1)", excluded);
        var rejected = item(batch, 4);
        reconciliation.decide(batch, rejected.id(), new ImportData.Decision(rejected.version(), ImportData.Action.NEW,
                excluded, null, null, null, null, null, true, null, null, null, null));
        jdbc.update("UPDATE import_batch SET last_error = 'EXCLUDED_ERROR'");
        jdbc.update("UPDATE import_item SET original_title = 'EXCLUDED_RAW_TITLE', reason = 'EXCLUDED_REASON' WHERE row_number = 2");
        jdbc.update("UPDATE catalog_metadata SET document = jsonb_set(document,'{year}','1984') WHERE external_id = 'Q990001'");
        String originalHash = jdbc.queryForObject("SELECT file_sha256 FROM import_batch", String.class);
        byte[] bytes = service.export();
        assertThat(new String(bytes, StandardCharsets.UTF_8)).doesNotContain("EXCLUDED_", "Q990002", excluded.toString(),
                unlinked.toString(), "PENDING_TITLE", "Filme suprimido", "Pendente", originalHash, "Q668", rejected.id().toString());
        var root = read(bytes);
        assertThat(root.path("format").asText()).isEqualTo(FORMAT);
        assertThat(JSON.treeToValue(root.path("scope"), Scope.class)).isEqualTo(new Scope(true, 1, 1, 1));
        for (var key : List.of("movie", "import_item", "source_record", "import_batch", "catalog_metadata",
                "recommendation_feedback", "recommendation_interest", "personal_rating"))
            assertThat(root.at("/counts/" + key).asInt()).as(key).isOne();
        assertThat(root.at("/counts/viewing_event").asInt()).isEqualTo(5);
        assertThat(root.at("/data/catalog_metadata/0/document/year").asInt()).isEqualTo(1984);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isEqualTo(3);
        clean();
        service.restore(bytes);
        assertThat(snapshot().path("data")).isEqualTo(root.path("data"));
        UUID again = upload(CSV);
        assertThat(again).isNotEqualTo(batch);
        reconciliation.begin(again);
        while (reconciliation.processNext(again)) { }
        assertThat(item(again, 2).state()).isEqualTo(ImportData.State.PENDING_DUPLICATE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Integer.class)).isEqualTo(5);
    }

    @Test void standaloneInterestsAndCorrectedViewingCommandsFollowCurrentCountryEvidence() {
        seed();
        for (var id : List.of("Q990002", "Q990003", "Q990004")) {
            jdbc.update("""
                    INSERT INTO catalog_metadata SELECT provider, ?, jsonb_set(document, '{id}', to_jsonb(?::text)),
                    fetched_at, expires_at, schema_version FROM catalog_metadata WHERE external_id = 'Q990001'""", id, id);
            jdbc.update("INSERT INTO recommendation_interest(id,strategy,external_id,score) VALUES (?, 'content-v1',?,0.6)", UUID.randomUUID(), id);
        }
        jdbc.update("UPDATE catalog_metadata SET document = document - 'productionCountries' WHERE external_id = 'Q990003'");
        jdbc.update("""
                UPDATE catalog_metadata SET document = jsonb_set(document, '{productionCountries,ids}', '["Q668"]')
                WHERE external_id = 'Q990004'""");
        var unverified = UUID.randomUUID();
        jdbc.update("INSERT INTO movie(id,user_title) VALUES (?, 'UNVERIFIED')", unverified);
        jdbc.update("UPDATE viewing_command SET movie_id = ? WHERE viewing_event_id IN (SELECT id FROM viewing_event)", unverified);
        var moved = jdbc.queryForObject("SELECT id FROM viewing_event WHERE command_id IS NOT NULL LIMIT 1", UUID.class);
        jdbc.update("UPDATE viewing_event SET movie_id = ? WHERE id = ?", unverified, moved);
        assertThat(service.scope()).isEqualTo(new Scope(true, 2, 1, 2));
        var bytes = service.export();
        assertThat(new String(bytes, StandardCharsets.UTF_8)).contains("Q990002")
                .doesNotContain("Q990003", "Q990004", moved.toString(), unverified.toString());
        var exported = read(bytes);
        assertThat(exported.at("/counts/movie").asInt()).isOne();
        assertThat(exported.at("/counts/recommendation_interest").asInt()).isEqualTo(2);
        assertThat(exported.at("/counts/viewing_command").asInt()).isEqualTo(4);
        clean();
        service.restore(bytes);
        assertThat(snapshot().path("data")).isEqualTo(exported.path("data"));
    }

    @Test void invalidCountryEvidenceAndOrphanedRowsAreRejectedBeforeRestoration() {
        seed();
        var root = snapshot();
        clean();
        for (var change : List.<java.util.function.Consumer<ObjectNode>>of(
                r -> ((ObjectNode) r.at("/data/catalog_metadata/0/document")).remove("productionCountries"),
                r -> ((ObjectNode) r.at("/data/catalog_metadata/0/document/productionCountries")).put("complete", false),
                r -> ((ObjectNode) r.at("/data/catalog_metadata/0/document/productionCountries")).putArray("ids").add("Q155").add("Q668"),
                r -> ((ObjectNode) r.path("scope")).put("retained", 2),
                r -> { r.withObject("data").putArray("movie_external_identity"); r.withObject("counts").put("movie_external_identity", 0); },
                r -> ((ObjectNode) r.at("/data/import_batch/0")).put("last_error", "PRIVATE"))) {
            var bad = root.deepCopy();
            change.accept(bad);
            assertThatThrownBy(() -> service.restore(JSON.writeValueAsBytes(bad))).isInstanceOf(HistoryProblem.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
        }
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
            }).doCallRealMethod().when(jdbc).query(contains("FROM platform WHERE"), any(RowCallbackHandler.class), any(Object[].class));
            assertThat(snapshot().path("data")).isEqualTo(before.path("data"));
            assertThat(snapshot().path("data").path("personal_rating").get(0).path("score_tenths").asInt()).isEqualTo(100);
        }
    }

    @Test void realHttpDownloadValidateAndConfirmUseSessionCsrfAndRemainOffline() throws Exception {
        seed();
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build()) {
            var download = angularGet(client, "/export");
            assertThat(download.statusCode()).isEqualTo(200);
            assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).contains("export-v2.json");
            assertThat(JSON.readTree(angularGet(client, "").body()).path("scope")).isEqualTo(JSON.readTree(download.body()).path("scope"));
            assertThat(download.headers().firstValue("Cache-Control")).hasValue("no-store");
            clean();
            var page = angularGet(client, "");
            String csrf = JSON.readTree(page.body()).path("csrf").path("token").asText();
            assertThat(csrf).isNotBlank();
            String preview = angularPreview(client, csrf, download.body().getBytes(StandardCharsets.UTF_8));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Integer.class)).isZero();
            var confirmed = angularPost(client, "/restore/confirm", csrf, "confirmed=true&previewToken=" + preview, false);
            assertThat(confirmed.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(confirmed.body()).path("saved").asBoolean()).isTrue();
            var history = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/frontend/history")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(history.statusCode()).isEqualTo(200);
            assertThat(history.body()).contains("Título pessoal fictício");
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
        assertThat(JSON.readTree(preview.body()).at("/preview/scope/partial").asBoolean()).isTrue();
        return JSON.readTree(preview.body()).path("preview").path("token").asText();
    }
    @Test void angularRealHttpExportPreviewAndRestorePreserveFilteredCollections() throws Exception {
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

package com.mayezer.streaminghistory;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.mayezer.streaminghistory.frontend.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.history.HistoryData.*;
import com.mayezer.streaminghistory.imports.*;
import com.mayezer.streaminghistory.ratings.RatingService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"})
class FrontendImportIntegrationTest {
    static final String BASE = "/api/frontend/imports", LARGE = "9007199254740993";
    static final FrontendMovie.Csrf CSRF = new FrontendMovie.Csrf("X-CSRF-TOKEN", "fictional");
    static final LocalDate DATE = LocalDate.of(2026, 1, 2);
    @Autowired FrontendImportService forms;
    @Autowired ImportService imports;
    @Autowired ImportWorker worker;
    @MockitoSpyBean ReconciliationService reconciliation;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @Value("${local.server.port}") int port;
    final JsonMapper json = new JsonMapper();

    @BeforeEach void isolate() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        clear();
    }
    @AfterEach void clear() {
        jdbc.execute("TRUNCATE import_scope, movie, catalog_metadata, candidate_refresh, recommendation_model CASCADE");
        jdbc.update("UPDATE recommendation_learning SET enabled = false WHERE singleton");
    }
    UUID upload(String rows) { return imports.upload("NETFLIX", NetflixCsvParser.FORMAT, "ficticio", true,
            new MockMultipartFile("file", ("Title,Date\n" + rows).getBytes(StandardCharsets.UTF_8))); }
    FrontendImports.Review review(UUID batch, int row) {
        return forms.review(batch, imports.report(batch, 0).items().get(row).id(), null, null, 0, 0, 0, CSRF);
    }
    HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build(); }
    HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> post(HttpClient client, String path, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", "application/x-www-form-urlencoded");
        if (token != null) request.header("X-CSRF-TOKEN", token);
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    String token(HttpClient client) throws Exception {
        var result = get(client, BASE); assertThat(result.statusCode()).isEqualTo(200);
        assertThat(result.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(result.headers().firstValue("Content-Security-Policy").orElse("")).doesNotContain("unsafe-");
        return json.readTree(result.body()).path("csrf").path("token").asText();
    }
    String path(FrontendImports.Review r) { return BASE + "/" + r.batchId() + "/items/" + r.item().id(); }
    HttpResponse<String> decide(HttpClient client, String token, FrontendImports.Review r, String action, String extra) throws Exception {
        return post(client, path(r), token, "version=" + r.version() + "&confirmed=true&action=" + action
                + (r.receipt() == null ? "" : "&receiptVersion=" + r.receipt().version()) + extra);
    }
    UUID add(HttpClient client, String token, UUID batch, int row, UUID movie) throws Exception {
        var r = review(batch, row);
        assertThat(decide(client, token, r, "NEW", "&movieId=" + movie).statusCode()).isEqualTo(200);
        return review(batch, row).event().id();
    }
    HttpResponse<String> multipart(HttpClient client, String token, String scope, String confirm, String contents) throws Exception {
        String boundary = "fictional-fe08-boundary";
        StringBuilder body = new StringBuilder();
        for (var entry : Map.of("source", "NETFLIX", "format", NetflixCsvParser.FORMAT, "scope", scope, "confirmNewScope", confirm).entrySet())
            body.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(entry.getKey()).append("\"\r\n\r\n").append(entry.getValue()).append("\r\n");
        body.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"fictional.csv\"\r\nContent-Type: text/csv\r\n\r\n")
                .append(contents).append("\r\n--").append(boundary).append("--\r\n");
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + BASE)).header("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (token != null) request.header("X-CSRF-TOKEN", token);
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
    }
    void counters(UUID batch) {
        var b = forms.report(batch, 0, CSRF).batch();
        assertThat(b.waiting() + b.pending() + b.rejected() + b.added() + b.linked() + b.duplicates() + b.ignored()).isEqualTo(b.total());
    }
    @Test void multipartStagingIsAtomicIdempotentScopedAndCreatesNoConsumption() throws Exception {
        var client = client(); String token = token(client);
        assertThat(multipart(client, token, "ficticio", "false", "Title,Date\nA,1/2/26").statusCode()).isEqualTo(422);
        assertThat(multipart(client, token, "ficticio", "true", "Title,Date\nA,broken,extra").statusCode()).isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM import_batch", Long.class)).isZero();
        String csv = "Title,Date\nA,1/2/26\n ,invalid";
        var result = multipart(client, token, "ficticio", "true", csv); assertThat(result.statusCode()).isEqualTo(200);
        UUID batch = UUID.fromString(json.readTree(result.body()).path("batchId").asText());
        assertThat(json.readTree(multipart(client, token, "ficticio", "false", csv).body()).path("batchId").asText()).isEqualTo(batch.toString());
        assertThat(json.readTree(multipart(client, token, "outro", "true", csv).body()).path("batchId").asText()).isNotEqualTo(batch.toString());
        var report = forms.report(batch, 0, CSRF); assertThat(report.batch().waiting()).isOne(); assertThat(report.batch().rejected()).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero(); counters(batch);
    }
    @Test void realSessionCsrfProtectsUploadWorkerAndDecisions() throws Exception {
        UUID batch = upload("A,1/2/26"); var r = review(batch, 0);
        var client = client(); String token = token(client);
        assertThat(multipart(client, null, "x", "true", "Title,Date\nA,1/2/26").statusCode()).isEqualTo(403);
        assertThat(multipart(client(), token, "x", "true", "Title,Date\nA,1/2/26").statusCode()).isEqualTo(403);
        assertThat(post(client, BASE + "/" + batch + "/process", null, "").statusCode()).isEqualTo(403);
        assertThat(post(client, path(r), null, "version=0&action=IGNORE&confirmed=true&reason=x").statusCode()).isEqualTo(403);
        assertThat(post(client, path(r), token, "action=IGNORE&confirmed=true&reason=x").statusCode()).isEqualTo(400);
        assertThat(review(batch, 0).item().state()).isEqualTo("WAITING");
    }
    @Test void localReadsPreserveOriginalDataPaginationAndNoMutationOrFingerprint() throws Exception {
        UUID first = history.createMovie("Homônimo", 1927), second = history.createMovie("Homônimo", 2026);
        UUID batch = upload(("Homônimo,1/2/26\n").repeat(26));
        var client = client(); String before = jdbc.queryForList("SELECT * FROM import_item ORDER BY id").toString();
        var report = get(client, BASE + "/" + batch + "?page=1"); assertThat(report.statusCode()).isEqualTo(200);
        assertThat(json.readTree(report.body()).path("records").path("items").size()).isOne();
        var r = review(batch, 0); assertThat(r.selectedMovie()).isNull(); assertThat(r.movies().items()).extracting(Movie::id).containsExactlyInAnyOrder(first, second);
        assertThat(r.item().originalDateText()).isEqualTo("1/2/26"); assertThat(r.item().observedDate()).isEqualTo(DATE);
        assertThat(get(client, path(r)).body()).doesNotContain("fingerprint", "file_sha256", "filename");
        assertThat(jdbc.queryForList("SELECT * FROM import_item ORDER BY id").toString()).isEqualTo(before);
        assertThat(history.summary(first).total()).isZero();
        for (String query : List.of("page=-1", "receiptPage=-1", "eventPage=-1", "movieId=invalid"))
            assertThat(get(client, path(r) + "?" + query).statusCode()).isEqualTo(400);
        assertThat(get(client, BASE + "/" + UUID.randomUUID() + "/items/" + r.item().id()).statusCode()).isEqualTo(404);
    }
    @Test void reviewUsesOneReadOnlyRepeatableReadSnapshotAcrossCandidates() {
        UUID batch = upload("Snapshot,1/2/26"); UUID item = review(batch, 0).item().id();
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isEqualTo(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
            var result = call.callRealMethod();
            try (var executor = Executors.newSingleThreadExecutor()) { executor.submit(() -> history.createMovie("Snapshot", 2026)).get(5, TimeUnit.SECONDS); }
            return result;
        }).when(reconciliation).review(eq(batch), eq(item), isNull(), eq(0), eq(0));
        assertThat(forms.review(batch, item, "Snapshot", null, 0, 0, 0, CSRF).movies().items()).isEmpty();
        assertThat(history.search("Snapshot", null, 0).total()).isOne();
    }
    @Test void explicitWorkerRequestAndResumeKeepConfirmedItemsAndRequireHumanDecisions() throws Exception {
        UUID movie = history.createMovie("A", 2026), batch = upload("A,1/2/26\nEpisódio: Parte 1,1/3/26");
        var client = client(); String token = token(client); UUID event = add(client, token, batch, 0, movie);
        jdbc.update("UPDATE import_batch SET state='INTERRUPTED' WHERE id=?", batch);
        assertThat(post(client, BASE + "/" + batch + "/process", token, "").statusCode()).isEqualTo(202);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (review(batch, 1).item().state().equals("WAITING") && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(review(batch, 1).item().state()).isEqualTo("PENDING_MATCH");
        // Wait for the final worker commit before cleanup.
        while (forms.report(batch, 0, CSRF).batch().state().equals("PROCESSING") && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(forms.report(batch, 0, CSRF).batch().state()).isEqualTo("AWAITING_REVIEW");
        assertThat(review(batch, 0).event().id()).isEqualTo(event); assertThat(history.summary(movie).total()).isOne(); counters(batch);
    }
    @Test void newDecisionRequiresConfirmationAndRejectsExactVersionReplayWithoutDuplicateConsumption() throws Exception {
        UUID movie = history.createMovie("A", 2026), batch = upload("A,1/2/26");
        var r = review(batch, 0); jdbc.update("UPDATE import_item SET version=? WHERE id=?", Long.parseLong(LARGE), r.item().id());
        r = review(batch, 0); assertThat(r.version()).isEqualTo(LARGE);
        var client = client(); String token = token(client);
        assertThat(post(client, path(r), token, "version=" + LARGE + "&action=NEW&movieId=" + movie).statusCode()).isEqualTo(422);
        assertThat(decide(client, token, r, "NEW", "&movieId=" + movie).statusCode()).isEqualTo(200);
        assertThat(decide(client, token, r, "NEW", "&movieId=" + movie).statusCode()).isEqualTo(409);
        var session = history.viewing(review(batch, 0).event().id());
        assertThat(session.timePrecision()).isEqualTo(Precision.DATE); assertThat(session.completion()).isEqualTo(Completion.UNKNOWN);
        assertThat(session.localTime()).isNull(); assertThat(session.zoneId()).isNull(); assertThat(session.occurredAt()).isNull();
        assertThat(history.summary(movie).total()).isOne(); counters(batch);
    }
    @Test void linkPreservesPreciseManualSessionAndZeroRatingAndDuplicateSharesReceipt() throws Exception {
        UUID movie = history.createMovie("A", 2026);
        UUID event = history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, DATE, LocalTime.of(20, 15, 37), -180, "America/Sao_Paulo",
                Precision.INSTANT, "Cinema", Completion.COMPLETED, false));
        ratings.save(movie, "0", 0L); var original = history.viewing(event);
        jdbc.update("UPDATE viewing_event SET version=? WHERE id=?", Long.parseLong(LARGE), event);
        UUID batch = upload("A,1/2/26\nA,1/2/26"); var client = client(); String token = token(client);
        var r = review(batch, 0); assertThat(r.events().items().getFirst().details()).contains("20:15:37", "-180", "America/Sao_Paulo", "Concluído", "Cinema");
        assertThat(decide(client, token, r, "LINK", "&eventId=" + event + "&targetVersion=" + LARGE).statusCode()).isEqualTo(200);
        var receipt = review(batch, 0).receipt();
        assertThat(decide(client, token, review(batch, 1), "DUPLICATE", "&receiptId=" + receipt.id() + "&targetVersion=" + receipt.version() + "&eventVersion=" + LARGE).statusCode()).isEqualTo(200);
        assertThat(history.viewing(event)).usingRecursiveComparison().ignoringFields("version").isEqualTo(original);
        assertThat(history.summary(movie).scoreTenths()).isZero(); assertThat(history.summary(movie).total()).isOne();
        assertThat(review(batch, 1).receipt().id()).isEqualTo(receipt.id()); counters(batch);
    }
    @Test void correctionPreservesOriginalFieldsAndIgnoreDoesNotCreateSessions() throws Exception {
        UUID batch = upload(" ,invalid\nEpisódio: Parte 1,1/3/26"); var client = client(); String token = token(client);
        var r = review(batch, 0);
        assertThat(decide(client, token, r, "CORRECT", "&title=Corrigido&date=2026-01-02").statusCode()).isEqualTo(200);
        var corrected = review(batch, 0); assertThat(corrected.item().originalTitle()).isEqualTo(" ");
        assertThat(corrected.item().originalDateText()).isEqualTo("invalid"); assertThat(corrected.item().searchTitle()).isEqualTo("Corrigido");
        assertThat(corrected.item().state()).isEqualTo("WAITING");
        assertThat(decide(client, token, review(batch, 1), "IGNORE", "&reason=Episodio").statusCode()).isEqualTo(200);
        assertThat(review(batch, 1).item().state()).isEqualTo("IGNORED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero(); counters(batch);
    }
    @Test void moveChangesWholeSessionWhileReassignMovesOnlyItsReceiptAndRollbackRequiresOrphanChoice() throws Exception {
        UUID first = history.createMovie("Homônimo", 1927), second = history.createMovie("Homônimo", 2026);
        ratings.save(first, "0", 0L); ratings.save(second, "10", 0L);
        UUID batch = upload("Homônimo,1/2/26\nHomônimo,1/2/26"); var client = client(); String token = token(client);
        UUID event = add(client, token, batch, 0, first); var current = review(batch, 0);
        assertThat(decide(client, token, current, "MOVE", "&movieId=" + second + "&targetVersion=" + current.event().version()).statusCode()).isEqualTo(200);
        current = review(batch, 0); assertThat(current.event().id()).isEqualTo(event); assertThat(current.event().movieId()).isEqualTo(second);
        long before = jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class);
        String target = "&movieId=" + first + "&targetVersion=" + current.event().version();
        assertThat(decide(client, token, current, "REASSIGN", target).statusCode()).isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isEqualTo(before);
        assertThat(review(batch, 0).event().id()).isEqualTo(event);
        assertThat(decide(client, token, current, "REASSIGN", target + "&orphan=KEEP").statusCode()).isEqualTo(200);
        assertThat(review(batch, 0).event().movieId()).isEqualTo(first); assertThat(history.viewing(event).origin()).isEqualTo("MANUAL");
        assertThat(history.summary(first).scoreTenths()).isZero(); assertThat(history.summary(second).scoreTenths()).isEqualTo(100); counters(batch);
    }
    @Test void suppressionDuplicateRecreationAndForgetRemainSeparateExplicitActions() throws Exception {
        UUID movie = history.createMovie("A", 2026), batch = upload("A,1/2/26\nA,1/2/26"); var client = client(); String token = token(client);
        UUID event = add(client, token, batch, 0, movie); var receipt = review(batch, 0).receipt();
        history.delete(event, history.viewing(event).version(), true); var suppressed = review(batch, 0);
        assertThat(suppressed.receipt().suppressed()).isTrue(); assertThat(suppressed.event()).isNull();
        assertThat(suppressed.actions()).extracting(FrontendImports.Action::value).containsExactly("RECREATE", "FORGET");
        assertThat(decide(client, token, review(batch, 1), "DUPLICATE", "&receiptId=" + receipt.id() + "&targetVersion=" + suppressed.receipt().version()).statusCode()).isEqualTo(200);
        assertThat(history.summary(movie).total()).isZero();
        assertThat(decide(client, token, suppressed, "RECREATE", "&movieId=" + movie).statusCode()).isEqualTo(200);
        var recreated = review(batch, 0); assertThat(recreated.event().id()).isNotEqualTo(event);
        assertThat(review(batch, 1).event().id()).isEqualTo(recreated.event().id());
        assertThat(decide(client, token, recreated, "FORGET", "&targetVersion=" + recreated.event().version() + "&reason=Ficticio&orphan=DELETE").statusCode()).isEqualTo(200);
        assertThat(history.summary(movie).total()).isZero(); assertThat(review(batch, 0).receipt()).isNull(); assertThat(review(batch, 1).receipt()).isNull();
        assertThat(review(batch, 1).item().state()).isEqualTo("IGNORED"); counters(batch);
    }
    @Test void staleReceiptAndConcurrentDecisionsCannotDuplicateOrOverwrite() throws Exception {
        UUID movie = history.createMovie("A", 2026), batch = upload("A,1/2/26"); var client = client(); String token = token(client); var r = review(batch, 0);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> decide(client, token, r, "NEW", "&movieId=" + movie).statusCode());
            var b = executor.submit(() -> decide(client, token, r, "NEW", "&movieId=" + movie).statusCode());
            assertThat(List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }
        var current = review(batch, 0); jdbc.update("UPDATE source_record SET version=version+1 WHERE id=?", current.receipt().id());
        assertThat(decide(client, token, current, "FORGET", "&targetVersion=" + current.event().version() + "&reason=Ficticio&orphan=DELETE").statusCode()).isEqualTo(409);
        assertThat(history.summary(movie).total()).isOne(); counters(batch);
    }
    @Test void invalidAndOversizedCsvReturnSafeJsonWithoutStaging() throws Exception {
        var client = client(); String token = token(client);
        var result = multipart(client, token, "ficticio", "true", "x".repeat(NetflixCsvParser.MAX_BYTES + 1));
        assertThat(result.statusCode()).isEqualTo(413); assertThat(json.readTree(result.body()).path("message").asText()).contains("10 MiB");
        assertThat(result.body()).doesNotContain("Exception", "/tmp/");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM import_batch", Long.class)).isZero();
    }
}

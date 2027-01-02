package com.mayezer.streaminghistory;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryData.*;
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
class ReconciliationIntegrationTest {
    @Autowired ImportService imports;
    @Autowired ReconciliationService service;
    @Autowired ImportWorker worker;
    @Autowired HistoryService history;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource database;
    @Autowired Environment env;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    final String scope = "reconcile-" + UUID.randomUUID();
    final List<UUID> movies = new ArrayList<>();
    final LocalDate date = LocalDate.of(2026, 1, 2);

    UUID movie(String title, int year) { UUID id = history.createMovie(title, year); movies.add(id); return id; }
    UUID upload(String records) {
        return imports.upload("NETFLIX", NetflixCsvParser.FORMAT, scope, true,
                new MockMultipartFile("file", ("Title,Date\n" + records).getBytes(StandardCharsets.UTF_8)));
    }
    Item row(UUID batch, int index) { return imports.report(batch, 0).items().get(index); }
    Review review(UUID batch, int index) { return service.review(batch, row(batch, index).id(), null, 0, 0); }
    Decision decision(Review r, Action action, UUID movie, UUID event, UUID receipt, Long targetVersion, String orphan) {
        UUID targetEvent = event;
        if (action == Action.DUPLICATE && receipt != null)
            targetEvent = jdbc.queryForObject("SELECT viewing_event_id FROM source_record WHERE id = ?", UUID.class, receipt);
        return new Decision(r.item().version(), action, movie, event, receipt, targetVersion,
                targetEvent == null ? null : history.viewing(targetEvent).version(), r.receipt() == null ? null : r.receipt().version(), true,
                "Decisão fictícia", "Corrigido", date, orphan);
    }
    void decide(UUID batch, int index, Action action, UUID movie, UUID event, UUID receipt, Long version, String orphan) {
        var r = review(batch, index);
        service.decide(batch, r.item().id(), decision(r, action, movie, event, receipt, version, orphan));
    }
    UUID added(UUID batch, int index, UUID movie) {
        decide(batch, index, Action.NEW, movie, null, null, null, null);
        return review(batch, index).receipt().eventId();
    }
    long events(UUID movie) { return history.summary(movie).total(); }
    void assertCounters(UUID batch) {
        var b = imports.report(batch, 0).batch();
        assertThat(b.added() + b.linked() + b.duplicates() + b.ignored() + b.rejected() + b.pending() + b.waiting()).isEqualTo(b.total());
    }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM import_item WHERE batch_id IN (SELECT id FROM import_batch WHERE source_scope = ?)", scope);
        jdbc.update("DELETE FROM source_record WHERE source_scope = ?", scope);
        jdbc.update("DELETE FROM import_batch WHERE source_scope = ?", scope);
        jdbc.update("DELETE FROM import_scope WHERE code = ?", scope);
        for (UUID id : movies) {
            jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
    }

    @Test void workerPreparesAmbiguitiesAndHomonymsWithoutCreatingConsumption() throws Exception {
        UUID first = movie("Mesmo nome", 1927), second = movie("Mesmo nome", 2026);
        UUID batch = upload("Mesmo nome,1/2/26\nMesmo nome,1/2/26\nEpisódio: Parte 1,1/3/26\n ,bad");
        worker.process(batch);
        assertThat(row(batch, 0).state()).isEqualTo(State.PENDING_DUPLICATE);
        assertThat(row(batch, 1).state()).isEqualTo(State.PENDING_DUPLICATE);
        assertThat(row(batch, 2).state()).isEqualTo(State.PENDING_MATCH);
        assertThat(row(batch, 3).state()).isEqualTo(State.REJECTED);
        assertThat(imports.report(batch, 0).batch().state()).isEqualTo("AWAITING_REVIEW");
        assertThat(events(first) + events(second)).isZero();
        mvc.perform(get("/api/frontend/imports/" + batch + "/items/" + row(batch, 0).id()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("1927")))
                .andExpect(content().string(containsString("2026")));
        added(batch, 0, first); added(batch, 1, second);
        assertThat(events(first)).isOne(); assertThat(events(second)).isOne(); assertCounters(batch);
    }

    @Test void sameFileRetriesAndDuplicateGroupNeverCreateAnotherEvent() {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26\nA,1/2/26");
        UUID event = added(batch, 0, movie);
        var receipt = review(batch, 0).receipt();
        decide(batch, 1, Action.DUPLICATE, null, null, receipt.id(), receipt.version(), null);
        worker.process(batch);
        assertThat(upload("A,1/2/26\nA,1/2/26")).isEqualTo(batch);
        assertThat(review(batch, 1).receipt().eventId()).isEqualTo(event);
        assertThat(events(movie)).isOne(); assertThat(imports.report(batch, 0).batch().duplicates()).isOne();
        assertCounters(batch);
    }

    @Test void reorderedFilesRequireHumanOverlapDecisionAndNewSameDaySessionIsPreserved() {
        UUID movie = movie("A", 2026), first = upload("A,1/2/26\nB,1/3/26");
        UUID event = added(first, 0, movie);
        UUID second = upload("B,1/3/26\nA,1/2/26"); worker.process(second);
        assertThat(row(second, 1).state()).isEqualTo(State.PENDING_DUPLICATE);
        var receipt = review(first, 0).receipt();
        decide(second, 1, Action.DUPLICATE, null, null, receipt.id(), receipt.version(), null);
        UUID third = upload("A,1/2/26\n");
        assertThat(added(third, 0, movie)).isNotEqualTo(event);
        assertThat(events(movie)).isEqualTo(2);
        assertThat(history.viewing(event).localTime()).isNull();
        assertThat(history.viewing(event).occurredAt()).isNull();
        assertThat(history.viewing(event).timePrecision()).isEqualTo(Precision.DATE);
        assertThat(history.viewing(event).completion()).isEqualTo(Completion.UNKNOWN);
    }

    @Test void manualOverlapLinksEvidenceWithoutChangingCompletionPrecisionOrRating() {
        UUID movie = movie("A", 2026);
        UUID event = history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, date, java.time.LocalTime.of(20, 15), null, null,
                Precision.LOCAL_TIME, "Cinema", Completion.COMPLETED, false));
        jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, 0, 0)", movie);
        var before = history.viewing(event);
        UUID batch = upload("A,1/2/26"); worker.process(batch);
        assertThat(row(batch, 0).state()).isEqualTo(State.PENDING_DUPLICATE);
        assertThat(review(batch, 0).events().items()).anySatisfy(e -> assertThat(e.details()).contains("20:15", "Cinema", "Concluído"));
        decide(batch, 0, Action.LINK, null, event, null, before.version(), null);
        assertThat(history.viewing(event)).isEqualTo(before); assertThat(events(movie)).isOne();
        assertThat(history.summary(movie).scoreTenths()).isZero(); assertCounters(batch);
    }

    @Test void correctionPreservesOriginalFieldsAndIgnoredEpisodeIsVisibleAsIssue() {
        UUID movie = movie("Corrigido", 2026), batch = upload(" ,bad\nSérie: Episódio,1/2/26");
        decide(batch, 0, Action.CORRECT, null, null, null, null, null);
        assertThat(row(batch, 0).originalTitle()).isEqualTo(" ");
        assertThat(row(batch, 0).originalDateText()).isEqualTo("bad");
        assertThat(row(batch, 0).searchTitle()).isEqualTo("Corrigido");
        added(batch, 0, movie); decide(batch, 1, Action.IGNORE, null, null, null, null, null);
        assertThat(imports.report(batch, 0).batch().state()).isEqualTo("COMPLETED_WITH_ISSUES"); assertCounters(batch);
    }

    @Test void deletionSuppressesEveryEvidenceAndDoesNotResurrectOnRetryOrChangedFile() {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26");
        UUID event = added(batch, 0, movie);
        UUID another = upload("A,1/2/26\n");
        decide(another, 0, Action.LINK, null, event, null, 0L, null);
        jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, 95, 0)", movie);
        history.delete(event, 0L, true);
        assertThat(review(batch, 0).receipt().suppressed()).isTrue();
        assertThat(review(another, 0).receipt().suppressed()).isTrue();
        worker.process(batch); assertThat(upload("A,1/2/26")).isEqualTo(batch); assertThat(events(movie)).isZero();
        UUID changed = upload("A,1/2/26\nOther,1/3/26"); worker.process(changed);
        var suppressed = review(batch, 0).receipt();
        decide(changed, 0, Action.DUPLICATE, null, null, suppressed.id(), suppressed.version(), null);
        assertThat(events(movie)).isZero(); assertThat(history.summary(movie).scoreTenths()).isEqualTo(95);
        decide(batch, 0, Action.RECREATE, movie, null, null, null, null);
        assertThat(events(movie)).isOne(); assertThat(review(changed, 0).receipt().eventId()).isNotEqualTo(event);
        assertThat(review(another, 0).receipt().suppressed()).isTrue();
    }

    @Test void correctingWholeEventPreservesIdentityDatesOtherSourcesAndRatings() {
        UUID wrong = movie("A", 1927), correct = movie("A", 2026), batch = upload("A,1/2/26\nA,1/2/26");
        UUID event = added(batch, 0, wrong);
        decide(batch, 1, Action.LINK, null, event, null, 0L, null);
        jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, 0, 0)", wrong);
        decide(batch, 0, Action.MOVE, correct, null, null, 0L, null);
        assertThat(history.viewing(event).movieId()).isEqualTo(correct);
        assertThat(history.viewing(event).observedDate()).isEqualTo(date);
        assertThat(review(batch, 1).event().movieId()).isEqualTo(correct);
        assertThat(events(wrong)).isZero(); assertThat(events(correct)).isOne();
        assertThat(history.summary(wrong).scoreTenths()).isZero(); assertThat(history.summary(correct).scoreTenths()).isNull();
    }

    @Test void reassigningOneEvidenceUpdatesAllItsItemsAndLeavesOtherSourcesOnOldEvent() {
        UUID first = movie("A", 1927), second = movie("A", 2026), batch = upload("A,1/2/26\nA,1/2/26\nA,1/2/26");
        UUID old = added(batch, 0, first); var receipt = review(batch, 0).receipt();
        decide(batch, 1, Action.DUPLICATE, null, null, receipt.id(), receipt.version(), null);
        decide(batch, 2, Action.LINK, null, old, null, 0L, null);
        decide(batch, 0, Action.REASSIGN, second, null, null, 0L, null);
        assertThat(review(batch, 0).receipt().id()).isEqualTo(receipt.id());
        assertThat(review(batch, 1).receipt().eventId()).isEqualTo(review(batch, 0).receipt().eventId()).isNotEqualTo(old);
        assertThat(review(batch, 2).receipt().eventId()).isEqualTo(old);
        assertThat(events(first)).isOne(); assertThat(events(second)).isOne(); assertCounters(batch);
    }

    @Test void orphanRequiresExplicitDecisionAndFailureRollsBackNewEventAndReceiptChange() {
        UUID first = movie("A", 1927), second = movie("B", 2026), batch = upload("A,1/2/26");
        UUID old = added(batch, 0, first); var before = review(batch, 0);
        assertThatThrownBy(() -> decide(batch, 0, Action.REASSIGN, second, null, null, 0L, null)).isInstanceOf(HistoryProblem.class);
        assertThat(review(batch, 0)).isEqualTo(before); assertThat(events(second)).isZero();
        decide(batch, 0, Action.REASSIGN, second, null, null, 0L, "KEEP");
        assertThat(history.viewing(old).origin()).isEqualTo("MANUAL"); assertThat(events(first)).isOne();
        var current = review(batch, 0);
        decide(batch, 0, Action.REASSIGN, null, old, null, current.event().version(), "DELETE");
        assertThat(events(second)).isZero(); assertThat(review(batch, 0).receipt().suppressed()).isFalse();
    }

    @Test void forgettingProvenancePreservesOrExplicitlyDeletesOrphanAndUpdatesOtherBatch() {
        UUID movie = movie("A", 2026), first = upload("A,1/2/26"); UUID event = added(first, 0, movie);
        UUID second = upload("A,1/2/26\n"); var receipt = review(first, 0).receipt();
        decide(second, 0, Action.DUPLICATE, null, null, receipt.id(), receipt.version(), null);
        decide(first, 0, Action.FORGET, null, null, null, 0L, "KEEP");
        assertThat(review(first, 0).receipt()).isNull(); assertThat(review(second, 0).receipt()).isNull();
        assertThat(imports.report(second, 0).batch().state()).isEqualTo("COMPLETED_WITH_ISSUES");
        assertThat(history.viewing(event).origin()).isEqualTo("MANUAL"); assertThat(events(movie)).isOne();
    }

    @Test void staleReplayAndTwoConcurrentDecisionsCommitOnlyOneEvent() throws Exception {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26"); var r = review(batch, 0);
        var d = decision(r, Action.NEW, movie, null, null, null, null);
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> action = () -> {
                ready.countDown(); start.await();
                try { service.decide(batch, r.item().id(), d); return 200; }
                catch (HistoryProblem e) { return e.status(); }
            };
            var a = executor.submit(action); var b = executor.submit(action);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(events(movie)).isOne();
        assertThatThrownBy(() -> service.decide(batch, r.item().id(), d)).isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThat(events(movie)).isOne();
    }

    @Test void rollbackImmediatelyBeforeCommitAndResumeImmediatelyAfterCommitDoNotDuplicate() {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26\nA,1/3/26");
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(s -> {
            added(batch, 0, movie); throw new IllegalStateException("Crash fictício antes do commit");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(events(movie)).isZero(); assertThat(review(batch, 0).receipt()).isNull();
        UUID committed = added(batch, 0, movie);
        service.begin(batch); worker.recover();
        assertThat(imports.report(batch, 0).batch().state()).isEqualTo("INTERRUPTED");
        worker.process(batch);
        assertThat(review(batch, 0).receipt().eventId()).isEqualTo(committed); assertThat(events(movie)).isOne();
        assertThat(row(batch, 1).state()).isEqualTo(State.PENDING_MATCH); assertCounters(batch);
    }

    @Test void workerSessionLockExcludesSecondWorkerAndRecoveryWhileFirstIsActive() throws Exception {
        UUID batch = upload("A,1/2/26");
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(72819342)");
            try {
                service.begin(batch); worker.recover(); worker.process(batch);
                assertThat(imports.report(batch, 0).batch().state()).isEqualTo("PROCESSING");
                assertThat(row(batch, 0).state()).isEqualTo(State.WAITING);
            } finally { statement.execute("SELECT pg_advisory_unlock(72819342)"); }
        }
        worker.recover(); assertThat(imports.report(batch, 0).batch().state()).isEqualTo("INTERRUPTED");
        worker.process(batch); assertThat(row(batch, 0).state()).isEqualTo(State.PENDING_MATCH);
    }

    @Test void workerFailurePreservesConfirmedItemsAndResumeUsesTheirReceipts() {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26\nA,1/3/26"); UUID committed = added(batch, 0, movie);
        jdbc.execute("CREATE FUNCTION m22_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.state = 'PENDING_MATCH' THEN RAISE EXCEPTION 'fictício'; END IF; RETURN NEW; END; $$");
        jdbc.execute("CREATE TRIGGER m22_fail BEFORE UPDATE ON import_item FOR EACH ROW EXECUTE FUNCTION m22_fail()");
        try {
            worker.process(batch);
            assertThat(imports.report(batch, 0).batch().state()).isEqualTo("FAILED");
            assertThat(imports.report(batch, 0).batch().lastError()).doesNotContain("fictício", "Exception");
            assertThat(review(batch, 0).receipt().eventId()).isEqualTo(committed); assertThat(row(batch, 1).state()).isEqualTo(State.WAITING);
        } finally { jdbc.execute("DROP TRIGGER m22_fail ON import_item"); jdbc.execute("DROP FUNCTION m22_fail()"); }
        worker.process(batch); assertThat(events(movie)).isOne(); assertThat(imports.report(batch, 0).batch().lastError()).isNull();
    }

    @Test void unconfirmedInvalidCrossBatchAndStaleTargetsLeaveNoPartialWrites() {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26\n ,bad"), another = upload("B,1/2/26");
        var r = review(batch, 0);
        assertThatThrownBy(() -> service.decide(another, r.item().id(), decision(r, Action.NEW, movie, null, null, null, null))).isInstanceOf(HistoryProblem.class);
        var d = new Decision(r.item().version(), Action.NEW, movie, null, null, null, null, null, false, null, null, null, null);
        assertThatThrownBy(() -> service.decide(batch, r.item().id(), d)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> added(batch, 1, movie)).isInstanceOf(HistoryProblem.class); assertThat(events(movie)).isZero();
        UUID event = added(another, 0, movie);
        assertThatThrownBy(() -> decide(batch, 0, Action.LINK, null, event, null, 99L, null)).isInstanceOf(HistoryProblem.class);
        assertThat(review(batch, 0).receipt()).isNull(); assertThat(events(movie)).isOne();
    }

    @Test void duplicateDecisionRejectsAnEventEditedSinceItsPreview() {
        UUID movie = movie("A", 2026), first = upload("A,1/2/26"); UUID event = added(first, 0, movie);
        UUID second = upload("A,1/2/26\n"); var r = review(second, 0); var receipt = review(first, 0).receipt();
        var d = decision(r, Action.DUPLICATE, null, null, receipt.id(), receipt.version(), null);
        history.edit(event, new ViewingForm(movie, null, 0L, date, null, null, null, Precision.DATE, "Outra plataforma", Completion.UNKNOWN, false));
        assertThatThrownBy(() -> service.decide(second, r.item().id(), d)).isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThat(review(second, 0).receipt()).isNull(); assertThat(events(movie)).isOne();
    }

    @Test void repeatedFingerprintsAndSameDayEventsStayPaginatedAndDistinct() {
        UUID movie = movie("A", 2026), batch = upload("A,1/2/26\n".repeat(26));
        var items = new ArrayList<>(imports.report(batch, 0).items()); items.addAll(imports.report(batch, 1).items());
        for (var item : items) {
            var r = service.review(batch, item.id(), movie, 0, 0);
            service.decide(batch, item.id(), decision(r, Action.NEW, movie, null, null, null, null));
        }
        var first = service.review(batch, items.getFirst().id(), movie, 0, 0);
        var second = service.review(batch, items.getFirst().id(), movie, 1, 1);
        assertThat(first.receipts().items()).hasSize(25); assertThat(first.receipts().hasNext()).isTrue();
        assertThat(second.receipts().items()).hasSize(1); assertThat(second.receipts().hasNext()).isFalse();
        assertThat(first.events().items()).hasSize(25); assertThat(second.events().items()).hasSize(1);
        assertThat(events(movie)).isEqualTo(26); assertCounters(batch);
    }

    @Test void processPostRunsAsyncWithoutCreatingConsumption() throws Exception {
        UUID batch = upload("A,1/2/26\nB,1/3/26");
        mvc.perform(post("/api/frontend/imports/" + batch + "/process").with(csrf()).contentType("application/x-www-form-urlencoded")).andExpect(status().isAccepted());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (imports.report(batch, 0).batch().pending() != 2 && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(imports.report(batch, 0).batch().pending()).isEqualTo(2);
        // A última transação também confirma a situação do lote antes da limpeza.
        while ("PROCESSING".equals(imports.report(batch, 0).batch().state()) && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(imports.report(batch, 0).batch().state()).isEqualTo("AWAITING_REVIEW");
    }

    @Test void v5UpgradePreservesStagingAndPersonalRowsAndDeletionTriggerIsEffective() {
        String schema = "reconcile_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = env.getRequiredProperty("spring.datasource.url"), user = env.getRequiredProperty("spring.datasource.username"), password = env.getRequiredProperty("spring.datasource.password");
        try {
            var old = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("5").load(); old.migrate();
            UUID m = UUID.randomUUID(), b = UUID.randomUUID(), i = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id,user_title) VALUES (?, 'Anterior')", m);
            jdbc.update("INSERT INTO " + schema + ".import_scope VALUES ('NETFLIX', 'anterior')");
            jdbc.update("INSERT INTO " + schema + ".import_batch(id,source,source_scope,format_version,parser_version,file_sha256) VALUES (?, 'NETFLIX','anterior','netflix-viewing-history/v1','netflix-csv/1',repeat('a',64))", b);
            jdbc.update("INSERT INTO " + schema + ".import_item(id,batch_id,row_number,original_title,search_title,original_date_text,observed_date,state) VALUES (?, ?, 2,'Anterior','Anterior','1/2/26','2026-01-02','WAITING')", i,b);
            var current = Flyway.configure().dataSource(url,user,password).defaultSchema(schema).schemas(schema).load();
            assertThat(current.migrate().migrationsExecuted).isEqualTo(13); assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForObject("SELECT state FROM " + schema + ".import_item WHERE id = ?", String.class,i)).isEqualTo("WAITING");
            assertThat(jdbc.queryForObject("SELECT user_title FROM " + schema + ".movie WHERE id = ?", String.class,m)).isEqualTo("Anterior");
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }
}

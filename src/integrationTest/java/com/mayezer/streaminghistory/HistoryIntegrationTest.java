package com.mayezer.streaminghistory;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;

import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"
})
@AutoConfigureMockMvc
class HistoryIntegrationTest {
    @Autowired HistoryService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired Environment environment;
    @Autowired MockMvc mvc;

    private ViewingForm form(UUID movie, String date, String platform) {
        return new ViewingForm(movie, UUID.randomUUID(), 0L, LocalDate.parse(date), null, null, null,
                Precision.DATE, platform, Completion.UNKNOWN, false);
    }

    private Filter filter(String title, LocalDate from, LocalDate to, String platform, Long min, Long max, String sort, int page) {
        return new Filter(title, from, to, platform, min, max, sort, page, null, null, null, null, null);
    }

    @Test
    @Transactional
    void filtersMetadataByIdentityWithoutMultiplyingViewingsOrDroppingUnknowns() throws Exception {
        var catalog = new CatalogRepository(jdbc);
        var now = java.time.Instant.now();
        UUID first = service.createMovie("Metadados fictícios A", 2026);
        UUID second = service.createMovie("Metadados fictícios B", 2026);
        UUID unknown = service.createMovie("Metadados fictícios C", null);
        for (UUID id : List.of(first, second, unknown)) service.add(form(id, "2026-12-01", "Plataforma fictícia"));
        service.add(form(first, "2026-12-02", "Plataforma fictícia"));
        for (int i = 0; i < 2; i++) {
            String id = "Q99988810" + (i + 1);
            var film = new Film(id, "Título fictício", null, 2026,
                    null, null, List.of(new Named(i == 0 ? "Q123" : "Q789", "Mesmo nome"), new Named("Q124", "Outro gênero")),
                    List.of(new Named("Q456", "Direção fictícia"), new Named("Q457", "Outra direção")), 1);
            catalog.save(new Snapshot(film, now, now.plusSeconds(3600)));
            catalog.associate(id, i == 0 ? first : second);
        }
        var filtered = service.history(new Filter("Metadados fictícios", LocalDate.parse("2026-12-01"),
                LocalDate.parse("2026-12-02"), "plataforma fictícia", 2L, 2L, "count", 0, null, null, null, " Q123 ", "Q456"));
        assertThat(filtered.total()).isEqualTo(1);
        assertThat(filtered.items()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(first);
            assertThat(row.total()).isEqualTo(2);
        });
        assertThat(service.history(filter("Metadados fictícios", null, null, null, null, null, null, 0)).items())
                .extracting(Summary::id).containsExactlyInAnyOrder(first, second, unknown);
        assertThat(service.history(new Filter("Metadados fictícios", null, null, null, null, null, null, 0,
                null, null, null, "Q123", "Q999")).total()).isZero();
        assertThat(service.history(new Filter("Metadados fictícios", null, null, null, null, null, null, 0,
                null, null, null, "Q123", null)).items()).extracting(Summary::id).containsExactly(first);
        assertThat(service.history(new Filter("Metadados fictícios", null, null, null, null, null, null, 0,
                null, null, null, null, "Q456")).items()).extracting(Summary::id).containsExactlyInAnyOrder(first, second);
        assertThat(service.history(new Filter("Metadados fictícios", null, null, null, null, null, null, 0,
                null, null, null, " ", "")).total()).isEqualTo(3);
        mvc.perform(get("/api/frontend/history").param("genre", "Q0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/frontend/movies/" + first + "/catalog")).andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.genres[0].id").value("Q123"))
                .andExpect(jsonPath("$.metadata.directors[0].id").value("Q456"));
    }

    @Test
    @Transactional
    void threeIndividualDatesCountsInclusiveFiltersAndDeletionPreserveMovie() {
        UUID movie = service.createMovie("Três sessões fictícias", null);
        UUID first = service.add(form(movie, "2026-12-01", "Plataforma A"));
        UUID second = service.add(form(movie, "2026-12-05", "Plataforma A"));
        UUID third = service.add(form(movie, "2026-12-10", null));
        assertThat(service.summary(movie).total()).isEqualTo(3);
        assertThat(service.viewings(movie, 0).items()).extracting(Viewing::observedDate)
                .containsExactly(LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-01"));
        assertThat(service.viewing(first).localTime()).isNull();
        assertThat(service.viewing(first).occurredAt()).isNull();
        assertThat(service.viewing(first).utcOffsetMinutes()).isNull();
        Page<Summary> filtered = service.history(filter("Três sessões", LocalDate.parse("2026-12-01"),
                LocalDate.parse("2026-12-05"), "plataforma a", 2L, 2L, "count", 0));
        assertThat(filtered.items()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(movie);
            assertThat(row.total()).isEqualTo(2);
            assertThat(row.lastDate()).isEqualTo(LocalDate.parse("2026-12-05"));
        });
        assertThatThrownBy(() -> service.delete(third, 0L, false)).isInstanceOf(HistoryProblem.class);
        service.delete(third, 0L, true);
        assertThat(service.summary(movie).total()).isEqualTo(2);
        assertThat(service.summary(movie).lastDate()).isEqualTo(LocalDate.parse("2026-12-05"));
        assertThat(service.viewings(movie, 0).items()).extracting(Viewing::id).containsExactlyInAnyOrder(first, second);
        service.delete(first, 0L, true);
        service.delete(second, 0L, true);
        assertThat(service.summary(movie).total()).isZero();
        assertThat(service.movie(movie).id()).isEqualTo(movie);
        assertThat(service.search("Três sessões fictícias", null, 0).items()).extracting(Movie::id).contains(movie);
    }

    @Test
    @Transactional
    void commandReplaySameDayConfirmationAndTombstoneAreIndependent() {
        UUID movie = service.createMovie("Repetição fictícia", 2026);
        ViewingForm first = form(movie, "2026-12-10", null);
        UUID id = service.add(first);
        assertThat(service.add(first)).isEqualTo(id);
        ViewingForm second = form(movie, "2026-12-10", null);
        assertThatThrownBy(() -> service.add(second)).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(422));
        ViewingForm confirmed = new ViewingForm(movie, second.commandId(), 0L, second.observedDate(), null, null,
                null, Precision.DATE, null, Completion.UNKNOWN, true);
        service.add(confirmed);
        assertThat(service.summary(movie).total()).isEqualTo(2);
        service.delete(id, 0L, true);
        assertThatThrownBy(() -> service.add(first)).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(409));
        assertThat(service.summary(movie).total()).isEqualTo(1);
    }

    @Test
    @Transactional
    void editsPreserveTimePrecisionAndStaleVersionsCannotOverwriteOrDelete() {
        UUID movie = service.createMovie("Correção fictícia", 2026);
        UUID id = service.add(form(movie, "2026-12-10", null));
        ViewingForm changed = new ViewingForm(movie, service.viewing(id).commandId(), 0L, LocalDate.parse("2026-12-11"),
                LocalTime.of(23, 30), -180, "America/Sao_Paulo", Precision.INSTANT, "Plataforma B", Completion.COMPLETED, false);
        service.edit(id, changed);
        Viewing saved = service.viewing(id);
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.occurredAt().toString()).isEqualTo("2026-12-12T02:30:00Z");
        assertThat(saved.origin()).isEqualTo("MANUAL");
        assertThat(saved.completion()).isEqualTo(Completion.COMPLETED);
        assertThatThrownBy(() -> service.edit(id, changed)).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(409));
        assertThatThrownBy(() -> service.delete(id, 0L, true)).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(409));
        assertThat(service.viewing(id)).isEqualTo(saved);
        ViewingForm dateOnly = new ViewingForm(movie, saved.commandId(), 1L, saved.observedDate(), null, null, null,
                Precision.DATE, null, Completion.UNKNOWN, false);
        service.edit(id, dateOnly);
        assertThat(service.viewing(id).occurredAt()).isNull();
        assertThat(service.viewing(id).localTime()).isNull();
        assertThat(service.viewing(id).utcOffsetMinutes()).isNull();
    }

    @Test
    @Transactional
    void homonymsStayIndependentSearchIsLiteralAndPagesHaveStableBoundaries() {
        String title = "Paginação_%_" + UUID.randomUUID();
        UUID first = service.createMovie(title, 2000);
        UUID second = service.createMovie(title, 2026);
        assertThat(first).isNotEqualTo(second);
        for (int i = 0; i < 24; i++) service.createMovie(title, null);
        Page<Movie> page = service.search(title, null, 0);
        Page<Movie> next = service.search(title, null, 1);
        assertThat(page.total()).isEqualTo(26);
        assertThat(page.items()).hasSize(25);
        assertThat(page.hasNext()).isTrue();
        assertThat(next.items()).hasSize(1).doesNotContainAnyElementsOf(page.items());
        assertThat(next.hasNext()).isFalse();
        assertThat(service.search(title, 2026, 0).items()).extracting(Movie::id).containsExactly(second);
        for (Movie movie : page.items()) service.add(form(movie.id(), "2026-12-10", null));
        service.add(form(next.items().getFirst().id(), "2026-12-10", null));
        Page<Summary> history = service.history(filter(title, null, null, null, null, null, null, 0));
        Page<Summary> historyNext = service.history(filter(title, null, null, null, null, null, "", 1));
        assertThat(history.total()).isEqualTo(26);
        assertThat(history.items()).hasSize(25);
        assertThat(historyNext.items()).hasSize(1).doesNotContainAnyElementsOf(history.items());
    }

    @Test
    void simultaneousSubmissionsCommitOneEvent() throws Exception {
        UUID movie = service.createMovie("Concorrência fictícia", null);
        ViewingForm command = form(movie, "2026-12-10", null);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<UUID> submit = () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Espera excedida");
                return service.add(command);
            };
            var one = executor.submit(submit);
            var two = executor.submit(submit);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(one.get(15, TimeUnit.SECONDS)).isEqualTo(two.get(15, TimeUnit.SECONDS));
            assertThat(service.summary(movie).total()).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", movie);
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", movie);
            jdbc.update("DELETE FROM movie WHERE id = ?", movie);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"DATE", "LOCAL_TIME", "INSTANT", "UNKNOWN_PRECISION"})
    @Transactional
    void databaseRejectsInconsistentTemporalFields(String precision) {
        UUID movie = service.createMovie("Restrição temporal fictícia", null);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO viewing_event (id, movie_id, observed_date, local_time, time_precision, completion, origin)
                VALUES (?, ?, '2026-12-10', ?, ?, 'UNKNOWN', 'MANUAL')
                """, UUID.randomUUID(), movie, precision.equals("DATE") ? LocalTime.NOON : null, precision))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void upgradesV1WithoutChangingExistingMovieAndRerunsWithoutChanges() {
        String schema = "migration_test_" + UUID.randomUUID().toString().replace("-", "");
        String url = environment.getRequiredProperty("spring.datasource.url");
        String username = environment.getRequiredProperty("spring.datasource.username");
        String password = environment.getRequiredProperty("spring.datasource.password");
        UUID movie = UUID.randomUUID();
        try {
            Flyway old = Flyway.configure().dataSource(url, username, password).defaultSchema(schema)
                    .schemas(schema).target("1").load();
            old.migrate();
            jdbc.update("INSERT INTO " + schema + ".movie (id, user_title) VALUES (?, ?)", movie, "Obra preservada");
            Flyway current = Flyway.configure().dataSource(url, username, password).defaultSchema(schema).schemas(schema).load();
            assertThat(current.migrate().migrationsExecuted).isEqualTo(16);
            assertThat(current.validateWithResult().validationSuccessful).isTrue();
            assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForObject("SELECT user_title FROM " + schema + ".movie WHERE id = ?", String.class, movie))
                    .isEqualTo("Obra preservada");
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    @Transactional
    void jsonFormWritesAndReadsTheSameCommittedStateWithCsrf() throws Exception {
        UUID movie = service.createMovie("Fluxo MVC fictício", null);
        mvc.perform(post("/api/frontend/viewings").with(csrf()).contentType("application/x-www-form-urlencoded").param("movieId", movie.toString())
                .param("commandId", UUID.randomUUID().toString()).param("observedDate", "2026-12-10")
                .param("timePrecision", "DATE").param("completion", "UNKNOWN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.movieId").value(movie.toString()));
        mvc.perform(get("/api/frontend/movies/" + movie)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].observedDate").value("2026-12-10"));
        mvc.perform(get("/api/frontend/history").param("title", "Fluxo MVC fictício"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Fluxo MVC fictício")));
    }
}

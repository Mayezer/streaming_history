package com.mayezer.streaminghistory;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.ratings.PersonalRating;

import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"
})
@AutoConfigureMockMvc
class RatingIntegrationTest {
    @Autowired RatingService ratings;
    @Autowired HistoryService history;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired Environment environment;
    @LocalServerPort int port;
    private final List<UUID> movies = new ArrayList<>();

    private UUID movie(String title) {
        UUID id = history.createMovie(title, 2026);
        movies.add(id);
        return id;
    }

    private UUID viewing(UUID movie, String date) {
        return history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, LocalDate.parse(date),
                null, null, null, Precision.DATE, "Plataforma fictícia", Completion.UNKNOWN, false));
    }

    @AfterEach
    void cleanup() {
        for (UUID id : movies) {
            jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM viewing_event WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM viewing_command WHERE movie_id = ?", id);
            jdbc.update("DELETE FROM movie WHERE id = ?", id);
        }
    }

    @Test
    void absentZeroCurrentOpinionAndRemovalNeverRegisterConsumption() {
        UUID id = movie("Avaliação fictícia sem consumo");
        assertThat(ratings.rating(id).scoreTenths()).isNull();
        ratings.save(id, "0", 0L);
        assertThat(ratings.rating(id).scoreTenths()).isZero();
        assertThat(ratings.rating(id).updatedAt()).isNotNull();
        ratings.save(id, "9,5", 1L);
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(95);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating WHERE movie_id = ?", Long.class, id)).isOne();
        ratings.delete(id, 2L);
        assertThat(ratings.rating(id).scoreTenths()).isNull();
        assertThat(ratings.rating(id).version()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating WHERE movie_id = ?", Long.class, id)).isZero();
        assertThat(history.summary(id).total()).isZero();
        assertThat(history.movie(id).id()).isEqualTo(id);
    }

    @Test
    void invalidPayloadsLeavePreviousScoreVersionAndTimestampUnchanged() {
        UUID id = movie("Rejeição fictícia sem perda");
        ratings.save(id, "8.7", 0L);
        var before = ratings.rating(id);
        for (String invalid : new String[]{null, "", "-1", "10,1", "9,55", "NaN", "Infinity", "1e1", "9.50"}) {
            assertThatThrownBy(() -> ratings.save(id, invalid, before.version())).isInstanceOfSatisfying(HistoryProblem.class,
                    error -> assertThat(error.status()).isEqualTo(422));
            assertThat(ratings.rating(id)).isEqualTo(before);
        }
    }

    @Test
    void staleEditsAndDeletesCannotOverwriteIncludingAfterRemovalAndRecreation() {
        UUID id = movie("Versões fictícias");
        ratings.save(id, "0", 0L);
        ratings.save(id, "9,5", 1L);
        assertConflict(() -> ratings.save(id, "2", 1L));
        assertConflict(() -> ratings.delete(id, 1L));
        ratings.delete(id, 2L);
        assertConflict(() -> ratings.save(id, "2", 0L));
        assertConflict(() -> ratings.delete(id, 2L));
        ratings.save(id, "10", 3L);
        assertConflict(() -> ratings.save(id, "2", 1L));
        assertConflict(() -> ratings.delete(id, 1L));
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(100);
        assertThat(ratings.rating(id).version()).isEqualTo(4);
    }

    @Test
    void deletingOneOrAllViewingsPreservesTheRatingAndRemovingRatingPreservesEvents() {
        UUID id = movie("Independência fictícia");
        UUID first = viewing(id, "2026-12-01");
        UUID second = viewing(id, "2026-12-05");
        UUID third = viewing(id, "2026-12-10");
        ratings.save(id, "9,5", 0L);
        var rating = ratings.rating(id);
        history.delete(third, 0L, true);
        assertThat(history.summary(id).total()).isEqualTo(2);
        assertThat(history.summary(id).lastDate()).isEqualTo(LocalDate.parse("2026-12-05"));
        assertThat(ratings.rating(id)).isEqualTo(rating);
        var events = history.viewings(id, 0);
        ratings.delete(id, rating.version());
        assertThat(history.viewings(id, 0)).isEqualTo(events);
        ratings.save(id, "7", ratings.rating(id).version());
        history.delete(first, 0L, true);
        history.delete(second, 0L, true);
        assertThat(history.summary(id).total()).isZero();
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(70);
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "update", "delete", "mixed"})
    void concurrentMutationsCommitOneAndRejectTheStaleForm(String operation) throws Exception {
        UUID id = movie("Concorrência de nota fictícia");
        if (!operation.equals("create")) ratings.save(id, "9,5", 0L);
        long version = ratings.rating(id).version();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> concurrentChange(id, version, operation.equals("delete"), ready, start));
            var two = executor.submit(() -> concurrentChange(id, version,
                    operation.equals("delete") || operation.equals("mixed"), ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(ratings.rating(id).version()).isEqualTo(version + 1);
        assertThat(history.summary(id).total()).isZero();
    }

    private int concurrentChange(UUID id, long version, boolean delete, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Espera excedida");
        try {
            if (delete) ratings.delete(id, version);
            else ratings.save(id, "7", version);
            return 200;
        } catch (HistoryProblem problem) { return problem.status(); }
    }

    @Test
    void ratingFiltersDistinguishAbsenceFromZeroAndKeepFilteredEventCounts() throws Exception {
        String title = "Faixa fictícia " + UUID.randomUUID();
        UUID absent = movie(title);
        UUID zero = movie(title);
        UUID high = movie(title);
        for (UUID id : List.of(absent, zero, high)) viewing(id, "2026-12-01");
        viewing(high, "2026-12-10");
        ratings.save(zero, "0", 0L);
        ratings.save(high, "9,5", 0L);
        assertThat(history.history(filter(title, "0", "0", false, 0)).items()).extracting(Summary::id).containsExactly(zero);
        assertThat(history.history(filter(title, null, null, true, 0)).items()).extracting(Summary::id).containsExactly(absent);
        var highRows = history.history(filter(title, "9.5", "10", false, 0));
        assertThat(highRows.items()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(high);
            assertThat(row.total()).isEqualTo(2);
            assertThat(row.scoreTenths()).isEqualTo(95);
        });
        mvc.perform(get("/history").param("title", title).param("minRating", "0").param("maxRating", "0"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Deslike")));
        mvc.perform(get("/history").param("minRating", "9,55")).andExpect(status().isBadRequest());
        mvc.perform(get("/history").param("minRating", "0").param("unrated", "true"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/history").param("unrated", "not-a-boolean")).andExpect(status().isBadRequest());
    }

    @Test
    void paginationRetainsRatingFiltersAndStableBoundaries() throws Exception {
        String title = "Paginação de notas " + UUID.randomUUID();
        for (int i = 0; i < 26; i++) {
            UUID id = movie(title);
            viewing(id, "2026-12-01");
            ratings.save(id, "9,5", 0L);
        }
        var first = history.history(filter(title, "9,5", "9,5", false, 0));
        var next = history.history(filter(title, "9,5", "9,5", false, 1));
        assertThat(first.total()).isEqualTo(26);
        assertThat(first.items()).hasSize(25);
        assertThat(next.items()).hasSize(1).doesNotContainAnyElementsOf(first.items());
        mvc.perform(get("/history").param("title", title).param("minRating", "9.5").param("maxRating", "9.5"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("minRating=9.5&amp;maxRating=9.5")))
                .andExpect(content().string(containsString("page=1")));
    }

    @Test
    void mvcSavesRejectsAndRemovesTheActualStoredRating() throws Exception {
        UUID id = movie("Avaliação MVC fictícia");
        String path = "/movies/" + id;
        mvc.perform(get(path)).andExpect(content().string(containsString("Sem avaliação")));
        mvc.perform(post(path + "/rating").with(csrf()).param("score", "9,5").param("version", "0"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl(path));
        var preserved = ratings.rating(id);
        mvc.perform(get(path)).andExpect(content().string(containsString("Amei")));
        assertThat(ratings.rating(id)).isEqualTo(preserved);
        mvc.perform(post(path + "/rating").with(csrf()).param("score", "9,55").param("version", "1"))
                .andExpect(status().isUnprocessableContent());
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(95);
        mvc.perform(post(path + "/rating/delete").with(csrf()).param("version", "0"))
                .andExpect(status().isConflict());
        mvc.perform(post(path + "/rating/delete").with(csrf()).param("version", "1"))
                .andExpect(status().isSeeOther());
        mvc.perform(get(path)).andExpect(content().string(containsString("Sem avaliação")));
        assertThat(history.summary(id).total()).isZero();
    }

    @Test
    void fourReactionButtonsSaveTheirExactScoresAndCanBeRemovedWithoutConsumption() throws Exception {
        UUID id = movie("Quatro reações fictícias");
        String path = "/movies/" + id;
        String[] scores = {"2,5", "5,0", "7,5", "10,0"};
        int[] tenths = {25, 50, 75, 100};
        for (int i = 0; i < scores.length; i++) {
            mvc.perform(post(path + "/rating").with(csrf()).param("score", scores[i]).param("version", Integer.toString(i)))
                    .andExpect(status().isSeeOther()).andExpect(redirectedUrl(path));
            assertThat(ratings.rating(id).scoreTenths()).isEqualTo(tenths[i]);
            assertThat(ratings.rating(id).version()).isEqualTo(i + 1);
            String html = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var buttons = java.util.regex.Pattern.compile("<button\\b[^>]*\\bname=\"score\"[^>]*>")
                    .matcher(html).results().map(java.util.regex.MatchResult::group).toList();
            assertThat(buttons).hasSize(4);
            String selected = "value=\"" + scores[i] + "\"";
            assertThat(buttons.stream().filter(tag -> tag.contains("aria-pressed=\"true\"")))
                    .singleElement().asString().contains(selected);
            assertThat(html).doesNotContain("name=\"score\" type=\"text\"", "Nota de 0 a 10");
            assertThat(history.summary(id).total()).isZero();
        }
        mvc.perform(post(path + "/rating/delete").with(csrf()).param("version", "4"))
                .andExpect(status().isSeeOther());
        assertThat(ratings.rating(id).scoreTenths()).isNull();
        assertThat(history.summary(id).total()).isZero();
    }

    @Test
    void opaqueOriginRatingUsesRenderedCsrfAndSession() throws Exception {
        UUID id = movie("Like HTTP fictício");
        URI page = URI.create("http://127.0.0.1:" + port + "/movies/" + id);
        URI target = URI.create(page + "/rating");
        try (var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
                var otherSession = HttpClient.newHttpClient()) {
            var rendered = client.send(HttpRequest.newBuilder(page).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(rendered.statusCode()).isEqualTo(200);
            var token = java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(rendered.body());
            assertThat(token.find()).isTrue();
            String fields = "score=7%2C5&version=0";
            String body = fields + "&_csrf=" + URLEncoder.encode(token.group(1), StandardCharsets.UTF_8);
            var request = HttpRequest.newBuilder(target).header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Origin", "null");
            assertThat(client.send(request.POST(HttpRequest.BodyPublishers.ofString(fields)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            assertThat(client.send(request.POST(HttpRequest.BodyPublishers.ofString(fields + "&_csrf=invalid")).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            assertThat(otherSession.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            assertThat(client.send(request.setHeader("Origin", "https://example.com")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            assertThat(ratings.rating(id).scoreTenths()).isNull();
            var saved = client.send(request.setHeader("Origin", "null").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(saved.statusCode()).isEqualTo(303);
            assertThat(ratings.rating(id).scoreTenths()).isEqualTo(75);
            assertThat(ratings.rating(id).version()).isEqualTo(1);
            assertThat(history.summary(id).total()).isZero();
        }
    }

    @Test
    void reactionRangeFiltersIncludeBothBoundariesAndKeepUnratedSeparate() throws Exception {
        String title = "Limites das reações " + UUID.randomUUID();
        for (int score : new int[]{0, 25, 26, 50, 51, 75, 76, 100}) {
            UUID id = movie(title);
            viewing(id, "2026-12-01");
            ratings.save(id, PersonalRating.format(score), 0L);
        }
        UUID unrated = movie(title);
        viewing(unrated, "2026-12-01");
        for (var choice : PersonalRating.Reaction.values()) {
            var rows = history.history(filter(title, choice.getMinimumScore(), choice.getScore(), false, 0));
            assertThat(rows.items()).extracting(Summary::scoreTenths).containsExactlyInAnyOrder(
                    PersonalRating.parse(choice.getMinimumScore()), PersonalRating.parse(choice.getScore()));
            assertThat(rows.items()).allSatisfy(row -> assertThat(row.ratingLabel()).isEqualTo(choice.getLabel()));
            mvc.perform(get("/history").param("title", title).param("minRating", choice.getMinimumScore()).param("maxRating", choice.getScore()))
                    .andExpect(status().isOk()).andExpect(content().string(containsString("2 filme(s) encontrado(s).")));
        }
        assertThat(history.history(filter(title, null, null, true, 0)).items()).extracting(Summary::id).containsExactly(unrated);
    }

    @Test
    void databaseRejectsOutOfRangeNullDuplicateAndOrphanRatings() {
        UUID id = movie("Restrições de nota fictícias");
        for (Integer score : new Integer[]{null, -1, 101}) {
            assertThatThrownBy(() -> jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, ?, 0)", id, score))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, 50, 0)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        ratings.save(id, "5", 0L);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO personal_rating(movie_id, score_tenths, version) VALUES (?, 60, 0)", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM movie WHERE id = ?", id)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void upgradesV2PreservingExistingMoviesAndEventsWithoutDefaultRatings() {
        String schema = "rating_migration_" + UUID.randomUUID().toString().replace("-", "");
        String url = environment.getRequiredProperty("spring.datasource.url");
        String user = environment.getRequiredProperty("spring.datasource.username");
        String password = environment.getRequiredProperty("spring.datasource.password");
        try {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).target("2").load().migrate();
            UUID movie = UUID.randomUUID();
            UUID event = UUID.randomUUID();
            jdbc.update("INSERT INTO " + schema + ".movie(id, user_title) VALUES (?, 'Obra prévia fictícia')", movie);
            jdbc.update("INSERT INTO " + schema + ".viewing_event(id, movie_id, observed_date, time_precision, completion, origin) "
                    + "VALUES (?, ?, '2026-12-01', 'DATE', 'UNKNOWN', 'MANUAL')", event, movie);
            var before = jdbc.queryForMap("SELECT * FROM " + schema + ".viewing_event WHERE id = ?", event);
            var flyway = Flyway.configure().dataSource(url, user, password).defaultSchema(schema).schemas(schema).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(10);
            assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForMap("SELECT * FROM " + schema + ".viewing_event WHERE id = ?", event)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT user_title FROM " + schema + ".movie WHERE id = ?", String.class, movie))
                    .isEqualTo("Obra prévia fictícia");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".personal_rating", Long.class)).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    private Filter filter(String title, String min, String max, boolean unrated, int page) {
        return new Filter(title, null, null, null, null, null, "last", page, min, max, unrated, null, null);
    }

    private void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(HistoryProblem.class,
                error -> assertThat(error.status()).isEqualTo(409));
    }
}

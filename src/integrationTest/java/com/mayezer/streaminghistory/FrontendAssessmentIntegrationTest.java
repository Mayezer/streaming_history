package com.mayezer.streaminghistory;

import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.mayezer.streaminghistory.frontend.*;
import com.mayezer.streaminghistory.availability.StreamingAvailabilityClient;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.ratings.*;
import com.mayezer.streaminghistory.recommendations.*;
import static com.mayezer.streaminghistory.history.HistoryData.*;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class FrontendAssessmentIntegrationTest {
    @Autowired FrontendAssessmentService forms;
    @Autowired RatingService ratings;
    @Autowired RecommendationRatingService recommendationRatings;
    @Autowired CandidateService candidates;
    @Autowired CandidateRepository repository;
    @Autowired CatalogRepository catalog;
    @MockitoSpyBean HistoryService history;
    @MockitoBean WikidataClient wikidata;
    @MockitoBean StreamingAvailabilityClient availability;
    @Autowired JdbcTemplate jdbc;
    @Value("${local.server.port}") int port;
    final JsonMapper json = new JsonMapper();
    static final FrontendMovie.Csrf CSRF = new FrontendMovie.Csrf("X-CSRF-TOKEN", "fictional");

    @BeforeEach void isolate() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        clear(); reset(wikidata, availability);
    }
    @AfterEach void clear() {
        reset(history);
        jdbc.execute("TRUNCATE movie, catalog_metadata, candidate_refresh, recommendation_model CASCADE");
        jdbc.update("UPDATE recommendation_learning SET enabled = false WHERE singleton");
    }
    List<Film> seed(int count) {
        var films = java.util.stream.IntStream.rangeClosed(1, count).mapToObj(i -> new Film("Q999886" + i,
                "Homônimo fictício", null, 1985, null, null, List.of(), List.of(), i, new ProductionCountries(List.of("Q155"), true))).toList();
        repository.replace(films, Instant.now()); return films;
    }
    void problem(int status, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(HistoryProblem.class, failure -> assertThat(failure.status()).isEqualTo(status));
    }
    UUID session(UUID movie, LocalDate date) {
        return history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, date, null, null, null,
                date == null ? Precision.UNKNOWN : Precision.DATE, null, Completion.INCOMPLETE, true));
    }

    @Test void localReactionsRemovalAndMonotonicVersionsPreserveZeroUnknownsAndEverySession() {
        UUID movie = history.createMovie("Fictício", null);
        assertThat(forms.rating(movie, CSRF).ratingScore()).isNull();
        assertThat(forms.rating(movie, CSRF).reaction()).isNull();
        ratings.save(movie, "0", 0L);
        assertThat(forms.rating(movie, CSRF).ratingScore()).isEqualTo("0,0");
        assertThat(forms.rating(movie, CSRF).reaction()).isEqualTo("DISLIKE");
        assertThat(history.summary(movie).total()).isZero();
        session(movie, null); session(movie, LocalDate.of(2026,12,1));
        var before = jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id");
        long version = 1;
        for (var reaction : PersonalRating.Reaction.values()) {
            ratings.save(movie, reaction.getScore(), version++);
            assertThat(forms.rating(movie, CSRF).reaction()).isEqualTo(reaction.name());
        }
        ratings.delete(movie, version++);
        var removed = forms.rating(movie, CSRF);
        assertThat(removed.ratingScore()).isNull(); assertThat(removed.ratingLabel()).isEqualTo("Sem avaliação");
        assertThat(removed.version()).isEqualTo(Long.toString(version));
        long current = version;
        problem(409, () -> ratings.save(movie, "7,5", 0L));
        problem(409, () -> ratings.delete(movie, current));
        for (String invalid : List.of("", "7.55", "-1", "10.1", "NaN")) problem(422, () -> ratings.save(movie, invalid, current));
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id")).isEqualTo(before);
        jdbc.update("UPDATE movie SET version = 9007199254740993 WHERE id = ?", movie);
        assertThat(forms.rating(movie, CSRF).version()).isEqualTo("9007199254740993");
    }

    @Test void recommendationOnlyCreatesFirstUnknownOrDatedSessionOnExplicitSuccessfulSaveAndRollsBackFailures() {
        var films = seed(2); String id = films.getFirst().id();
        var form = forms.recommendationRating(id, CSRF);
        assertThat(form.movieId()).isNull(); assertThat(form.viewings()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        problem(422, () -> recommendationRatings.save(id, "7.55", 0L, null));
        problem(409, () -> recommendationRatings.save(id, "7,5", 7L, null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        recommendationRatings.save(id, "5,0", 0L, null);
        UUID movie = forms.recommendationRating(id, CSRF).movieId();
        var event = history.viewings(movie, 0).items().getFirst();
        assertThat(event.timePrecision()).isEqualTo(Precision.UNKNOWN);
        assertThat(event.observedDate()).isNull(); assertThat(event.completion()).isEqualTo(Completion.UNKNOWN);
        assertThat(event.localTime()).isNull(); assertThat(event.zoneId()).isNull();
        assertThat(candidates.recommendations().items()).noneMatch(item -> item.candidate().snapshot().film().id().equals(id));
        recommendationRatings.save(id, "10,0", 1L, LocalDate.of(2026,12,2));
        problem(409, () -> recommendationRatings.save(id, "10,0", 1L, null));
        assertThat(history.summary(movie).total()).isOne(); assertThat(history.viewing(event.id()).observedDate()).isNull();
        assertThat(ratings.rating(movie).label()).isEqualTo("Amei");
        String second = films.getLast().id();
        recommendationRatings.save(second, "7,5", 0L, LocalDate.of(2026,12,3));
        var dated = history.viewings(forms.recommendationRating(second, CSRF).movieId(), 0).items().getFirst();
        assertThat(dated.timePrecision()).isEqualTo(Precision.DATE); assertThat(dated.observedDate()).isEqualTo(LocalDate.of(2026,12,3));
        assertThat(dated.localTime()).isNull(); assertThat(dated.completion()).isEqualTo(Completion.UNKNOWN);
    }

    @Test void interestUsesCurrentStrategyAndOriginalIdWithoutCreatingMoviesRatingsOrConsumption() {
        String id = seed(1).getFirst().id();
        var initial = forms.preferences(id, false, CSRF);
        assertThat(initial.interestId()).isNull();
        candidates.markInterest(id, initial.strategy(), false);
        var marked = forms.preferences(id, false, CSRF);
        candidates.markInterest(id, initial.strategy(), false);
        assertThat(forms.preferences(id, false, CSRF).interestId()).isEqualTo(marked.interestId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        candidates.undoInterest(id, initial.strategy(), marked.interestId());
        candidates.markInterest(id, initial.strategy(), false);
        var renewed = forms.preferences(id, false, CSRF);
        assertThat(renewed.interestId()).isNotEqualTo(marked.interestId());
        problem(409, () -> candidates.undoInterest(id, initial.strategy(), marked.interestId()));
        problem(409, () -> candidates.markInterest(id, "ridge-v4-0123456789abcdef", false));
        assertThat(forms.preferences(id, false, CSRF).interestId()).isEqualTo(renewed.interestId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
    }

    @Test void dismissAndUndoKeepIdentityRatingsSessionsAndRejectOldSharedVersions() {
        String id = seed(1).getFirst().id(); UUID movie = catalog.associate(id, null);
        ratings.save(movie, "0", 0L); UUID event = session(movie, null);
        var form = forms.preferences(id, true, CSRF);
        candidates.markInterest(id, form.strategy(), true);
        candidates.dismiss(id, Long.valueOf(form.version()));
        var item = forms.feedback(0, CSRF).items().getFirst();
        assertThat(item.movieId()).isEqualTo(movie); assertThat(item.version()).isEqualTo("2");
        assertThat(candidates.rewatchRecommendations().items()).isEmpty();
        problem(409, () -> candidates.dismiss(id, 1L));
        ratings.save(movie, "7,5", 2L);
        problem(409, () -> candidates.undoFeedback(movie, 2L));
        candidates.undoFeedback(movie, 3L);
        assertThat(forms.feedback(0, CSRF).items()).isEmpty();
        problem(409, () -> candidates.dismiss(id, 1L));
        assertThat(forms.preferences(id, true, CSRF).version()).isEqualTo("4");
        assertThat(history.viewing(event).completion()).isEqualTo(Completion.INCOMPLETE);
        assertThat(history.summary(movie).total()).isOne(); assertThat(ratings.rating(movie).score()).isEqualTo("7,5");
        assertThat(candidates.interests(form.strategy())).containsKey(id);
        assertThat(candidates.recommendations().items()).isEmpty();
    }

    @Test void dismissedPaginationKeepsHomonymIdentitiesAndFormsNeverWriteOrCallExternalSources() {
        var films = seed(27);
        for (var film : films) candidates.dismiss(film.id(), 0L);
        var before = jdbc.queryForList("SELECT * FROM movie ORDER BY id");
        assertThat(forms.feedback(0, CSRF).items()).hasSize(25); assertThat(forms.feedback(0, CSRF).hasNext()).isTrue();
        assertThat(forms.feedback(1, CSRF).items()).hasSize(2); assertThat(forms.feedback(1, CSRF).hasNext()).isFalse();
        assertThat(forms.feedback(2, CSRF).items()).isEmpty(); assertThat(forms.feedback(2, CSRF).total()).isEqualTo(27);
        assertThat(forms.feedback(0, CSRF).items()).extracting(FrontendAssessment.Dismissed::movieId).doesNotHaveDuplicates();
        problem(400, () -> forms.feedback(-1, CSRF)); problem(400, () -> forms.preferences("invalid", false, CSRF));
        problem(404, () -> forms.preferences(films.getFirst().id(), false, CSRF));
        assertThat(jdbc.queryForList("SELECT * FROM movie ORDER BY id")).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        verifyNoInteractions(wikidata, availability);
    }

    @Test void assessmentReadsUseOneReadOnlySnapshotAcrossConcurrentRatingAndViewingChanges() throws Exception {
        UUID movie = history.createMovie("Snapshot fictício", null); ratings.save(movie, "0", 0L);
        var read = new CountDownLatch(1); var resume = new CountDownLatch(1);
        doAnswer(call -> {
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            read.countDown(); assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue(); return call.callRealMethod();
        }).when(history).summary(movie);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> forms.rating(movie, CSRF));
            try { assertThat(read.await(10, TimeUnit.SECONDS)).isTrue(); ratings.save(movie, "10", 1L); session(movie, null); }
            finally { resume.countDown(); }
            var result = pending.get(10, TimeUnit.SECONDS);
            assertThat(result.viewings()).isZero(); assertThat(result.ratingScore()).isEqualTo("0,0"); assertThat(result.version()).isEqualTo("1");
        } finally { resume.countDown(); reset(history); }
    }

    HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build(); }
    HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> post(HttpClient client, String path, String token, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", "application/x-www-form-urlencoded");
        if (token != null) builder.header("X-CSRF-TOKEN", token);
        return client.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    String token(HttpClient client, String path) throws Exception {
        var response = get(client, path); assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(response.headers().firstValue("Content-Security-Policy").orElse("")).doesNotContain("unsafe-");
        return json.readTree(response.body()).path("csrf").path("token").asText();
    }

    @Test void realHttpLocalRatingSessionCsrfValidationRemovalAndReplayKeepOtherSessions() throws Exception {
        UUID movie = history.createMovie("HTTP fictício", null); session(movie, null);
        String path = "/api/frontend/movies/" + movie + "/rating";
        var client = client(); String token = token(client, path);
        assertThat(post(client, path, null, "score=0&version=0").statusCode()).isEqualTo(403);
        assertThat(post(client(), path, token, "score=0&version=0").statusCode()).isEqualTo(403);
        assertThat(post(client, path, token, "score=0&version=0").statusCode()).isEqualTo(200);
        assertThat(post(client, path, token, "score=0&version=0").statusCode()).isEqualTo(409);
        assertThat(post(client, path, token, "score=7.55&version=1").statusCode()).isEqualTo(422);
        assertThat(post(client, path + "/delete", token, "version=1").statusCode()).isEqualTo(200);
        assertThat(post(client, path, token, "score=10&version=0").statusCode()).isEqualTo(409);
        assertThat(history.summary(movie).total()).isOne(); assertThat(ratings.rating(movie).scoreTenths()).isNull();
    }

    @Test void realHttpPreferencesAndRecommendationRatingPreserveSpecificEffects() throws Exception {
        String id = seed(1).getFirst().id(), base = "/api/frontend/recommendations/" + id;
        var client = client(); String token = token(client, base + "/preferences");
        assertThat(post(client, base + "/interest", token, "strategy=content-v2&rewatch=false").statusCode()).isEqualTo(200);
        UUID interest = candidates.interests("content-v2").get(id).id();
        assertThat(post(client, base + "/interest/delete", token, "strategy=content-v2&interestId=" + interest).statusCode()).isEqualTo(200);
        assertThat(post(client, base + "/interest/delete", token, "strategy=content-v2&interestId=" + interest).statusCode()).isEqualTo(409);
        assertThat(post(client, base + "/feedback", token, "version=0").statusCode()).isEqualTo(200);
        var feedback = forms.feedback(0, CSRF).items().getFirst();
        assertThat(post(client, "/api/frontend/movies/" + feedback.movieId() + "/feedback/delete", token, "version=1").statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        token = token(client, base + "/rating");
        assertThat(post(client, base + "/rating", token, "version=2&score=7.5&date=2026-02-30").statusCode()).isEqualTo(400);
        assertThat(post(client, base + "/rating", token, "version=2&score=7.5").statusCode()).isEqualTo(200);
        assertThat(history.summary(feedback.movieId()).total()).isOne();
        assertThat(history.viewings(feedback.movieId(), 0).items().getFirst().timePrecision()).isEqualTo(Precision.UNKNOWN);
        verifyNoInteractions(wikidata, availability);
    }
}

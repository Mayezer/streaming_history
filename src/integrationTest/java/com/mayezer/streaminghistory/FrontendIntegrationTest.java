package com.mayezer.streaminghistory;

import java.net.URI;
import java.net.http.*;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mayezer.streaminghistory.frontend.FrontendService;
import com.mayezer.streaminghistory.frontend.FrontendHistory;
import com.mayezer.streaminghistory.frontend.FrontendStatistics;
import com.mayezer.streaminghistory.frontend.FrontendMovies;
import com.mayezer.streaminghistory.statistics.StatisticsData;
import com.mayezer.streaminghistory.catalog.CatalogRepository;
import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryData.*;
import com.mayezer.streaminghistory.ratings.RatingService;
import com.mayezer.streaminghistory.statistics.StatisticsService;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
@Transactional
class FrontendIntegrationTest {
    @Autowired FrontendService frontend;
    @MockitoSpyBean HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean StatisticsService statistics;
    @Value("${local.server.port}") int port;

    @BeforeEach void isolate() {
        reset(statistics);
        reset(history);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE movie CASCADE");
    }
    UUID movie(String title, String date, String score) {
        UUID id = history.createMovie(title, null);
        if (date != null) event(id, date.equals("UNKNOWN") ? null : LocalDate.parse(date));
        if (score != null) ratings.save(id, score, 0L);
        return id;
    }
    void event(UUID id, LocalDate date) {
        history.add(new ViewingForm(id, UUID.randomUUID(), 0L, date, null, null, null,
                date == null ? Precision.UNKNOWN : Precision.DATE, null, Completion.UNKNOWN, true));
    }

    @Test void localMoviesMatchClassicSearchIncludingUnviewedHomonymsUnknownYearsAndPagination() {
        UUID first = history.createMovie("Mesmo título fictício", null);
        UUID second = history.createMovie("Mesmo título fictício", 2026);
        movie("Somente avaliado", null, "0");
        for (int i = 0; i < 27; i++) history.createMovie("Outro filme fictício " + i, 2025);
        for (var filter : List.of(new FrontendMovies.Filter(null, null, null),
                new FrontendMovies.Filter("Mesmo título", null, 0), new FrontendMovies.Filter("  mesmo  ", 2026, 0),
                new FrontendMovies.Filter("", null, 1), new FrontendMovies.Filter("inexistente", null, 0),
                new FrontendMovies.Filter(null, null, 5))) {
            var expected = history.search(filter.title(), filter.year(), filter.pageNumber());
            var actual = frontend.movies(filter);
            assertThat(actual.items()).containsExactlyElementsOf(expected.items().stream().map(row ->
                    new FrontendMovies.Movie(row.id(), row.title(), row.year())).toList());
            assertThat(actual.total()).isEqualTo(expected.total());
            assertThat(actual.number()).isEqualTo(expected.number());
            assertThat(actual.hasNext()).isEqualTo(expected.hasNext());
        }
        assertThat(frontend.movies(new FrontendMovies.Filter("Mesmo título", null, 0)).items())
                .extracting(FrontendMovies.Movie::id).containsExactlyInAnyOrder(first, second);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT score_tenths FROM personal_rating", Integer.class)).isZero();
    }

    @Test void localMoviesPreserveLiteralSearchAndRejectInvalidLimitsThroughJava() {
        history.createMovie("Obra 100%_fictícia", 2026);
        history.createMovie("Obra semelhante", 2026);
        assertThat(frontend.movies(new FrontendMovies.Filter("%_", null, 0)).total()).isOne();
        for (var filter : List.of(new FrontendMovies.Filter("a".repeat(301), null, 0),
                new FrontendMovies.Filter(null, 0, 0), new FrontendMovies.Filter(null, 10000, 0),
                new FrontendMovies.Filter(null, null, -1))) {
            assertThatThrownBy(() -> frontend.movies(filter)).isInstanceOf(HistoryProblem.class)
                    .satisfies(error -> assertThat(((HistoryProblem) error).status()).isEqualTo(400));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void localSearchRunsUnderReadOnlyRepeatableReadAndRealHttpReturnsTheExplicitContract() throws Exception {
        try {
            UUID id = history.createMovie("Busca HTTP fictícia", null);
            doAnswer(invocation -> {
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                return invocation.callRealMethod();
            }).when(history).search(any(), any(), anyInt());
            assertThat(frontend.movies(new FrontendMovies.Filter("Busca", null, 0)).items()).singleElement()
                    .satisfies(movie -> assertThat(movie.id()).isEqualTo(id));
            try (var client = HttpClient.newHttpClient()) {
                var result = get(client, "/api/frontend/movies/search?title=Busca&page=0");
                assertThat(result.statusCode()).isEqualTo(200);
                assertThat(result.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
                var body = JsonMapper.builder().build().readTree(result.body());
                assertThat(body.path("total").asLong()).isOne();
                assertThat(body.path("items").get(0).path("id").asString()).isEqualTo(id.toString());
                assertThat(body.path("items").get(0).path("year").isNull()).isTrue();
                for (String query : List.of("year=bad", "year=0", "year=10000", "page=-1", "page=1.5")) {
                    assertThat(get(client, "/api/frontend/movies/search?" + query).statusCode()).isEqualTo(400);
                }
                assertThat(get(client, "/").statusCode()).isEqualTo(302);
                assertThat(get(client, "/").headers().firstValue("Location")).contains("/app/");
                assertThat(get(client, "/movies/search").statusCode()).isEqualTo(302);
                assertThat(get(client, "/movies/search").headers().firstValue("Location")).contains("/app/movies/search");
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        } finally { reset(history); jdbc.execute("TRUNCATE movie CASCADE"); }
    }

    @Test void emptyAndRatedOnlyLibrariesDoNotInventConsumptionOrAnAverage() {
        movie("Somente avaliado", null, "10");
        var overview = frontend.overview();
        assertThat(overview.summary().films()).isZero();
        assertThat(overview.summary().viewings()).isZero();
        assertThat(overview.summary().averageLabel()).isEqualTo("Sem avaliações");
        assertThat(overview.recent()).isEmpty();
    }

    @Test void recentMoviesAreBoundedAndCountsDatesAndZeroFollowTheExistingRules() {
        UUID zero = movie("Mesmo título", "2026-12-24", "0");
        event(zero, null); event(zero, LocalDate.of(2026, 12, 24));
        movie("Mesmo título", "UNKNOWN", null);
        for (int day = 1; day <= 6; day++) movie("Filme " + day, "2026-12-0" + day, null);
        movie("Somente avaliado", null, "10");
        var beforeEvents = jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id");
        var beforeRatings = jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id");
        var overview = frontend.overview();
        assertThat(overview.summary().films()).isEqualTo(8);
        assertThat(overview.summary().viewings()).isEqualTo(10);
        assertThat(overview.summary().ratedFilms()).isOne();
        assertThat(overview.summary().averageLabel()).isEqualTo("0,00");
        assertThat(overview.summary().undatedViewings()).isEqualTo(2);
        assertThat(overview.recent()).hasSize(6);
        assertThat(overview.recent().getFirst().id()).isEqualTo(zero);
        assertThat(overview.recent().getFirst().viewings()).isEqualTo(3);
        assertThat(overview.recent().getFirst().ratingLabel()).isEqualTo("Deslike");
        assertThat(overview.recent().getFirst().year()).isNull();
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id")).isEqualTo(beforeEvents);
        assertThat(jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id")).isEqualTo(beforeRatings);
    }

    @Test void unknownDatesAndMissingRatingsRemainExplicitAndEditsAppearOnNextRead() {
        UUID id = movie("Sem data", "UNKNOWN", null);
        assertThat(frontend.overview().recent().getFirst().lastDate()).isNull();
        assertThat(frontend.overview().recent().getFirst().ratingLabel()).isEqualTo("Sem avaliação");
        ratings.save(id, "10", 0L);
        assertThat(frontend.overview().summary().averageLabel()).isEqualTo("10,00");
        var event = history.viewings(id, 0).items().getFirst();
        history.delete(event.id(), event.version(), true);
        assertThat(frontend.overview().recent()).isEmpty();
        assertThat(ratings.rating(id).scoreTenths()).isEqualTo(100);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void localOpticalAssetsRetainMimeTypesAndSecurityHeadersOverRealHttp() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var manifest = JsonMapper.builder().build().readTree(get(client, "/ui/fonts/sources.json").body());
            assertThat(manifest.path("fonts").size()).isEqualTo(12);
            for (var font : manifest.path("fonts")) {
                var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ui/fonts/" + font.path("file").asString())).GET().build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.headers().firstValue("Content-Type")).contains("font/woff2");
                assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
                assertThat(response.body()).hasSize(font.path("bytes").asInt());
                assertThat(java.util.Arrays.copyOf(response.body(), 4)).containsExactly((byte) 'w', (byte) 'O', (byte) 'F', (byte) '2');
            }
            var illustration = get(client, "/ui/images/clapperboard.svg");
            assertThat(illustration.statusCode()).isEqualTo(200);
            assertThat(illustration.headers().firstValue("Content-Type")).contains("image/svg+xml");
            assertThat(illustration.headers().firstValue("Content-Security-Policy").orElseThrow()).contains("default-src 'self'").doesNotContain("unsafe-");
            assertThat(illustration.body()).contains("viewBox=\"0 0 240 320\"").doesNotContain("<script", "https://");
            for (String file : List.of("space-grotesk-OFL.txt", "space-mono-OFL.txt", "ubuntu-UFL.txt"))
                assertThat(get(client, "/ui/fonts/" + file).statusCode()).isEqualTo(200);
            assertThat(get(client, "/ui/images/missing.svg").statusCode()).isEqualTo(404);
            assertThat(get(client, "/ui/fonts/missing.woff2").statusCode()).isEqualTo(404);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void realHttpServesAotAssetsAndPrivateJsonWithNoInlineCodeOrAssetFallback() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var shell = get(client, "/app/");
            assertThat(shell.statusCode()).isEqualTo(200);
            assertThat(shell.body()).contains("<app-root>", "<base href=\"/app/\">", "noscript");
            assertThat(shell.body()).doesNotContain("<style", "style=", "onload=", "unsafe-inline", "https://");
            for (String directive : List.of("default-src 'self'", "form-action 'self'", "frame-ancestors 'none'"))
                assertThat(shell.headers().firstValue("Content-Security-Policy").orElseThrow()).contains(directive);
            var files = Pattern.compile("(?:src|href)=\"(/ui/[^\"]+\\.(?:js|css))\"").matcher(shell.body());
            int count = 0;
            while (files.find()) {
                var asset = get(client, files.group(1));
                assertThat(asset.statusCode()).isEqualTo(200);
                assertThat(asset.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
                assertThat(asset.body()).isNotEmpty(); count++;
            }
            assertThat(count).isGreaterThanOrEqualTo(2);
            assertThat(get(client, "/app/nested/future").body()).contains("<app-root>");
            assertThat(get(client, "/ui/missing.js").statusCode()).isEqualTo(404);
            var api = get(client, "/api/frontend/overview");
            assertThat(api.statusCode()).isEqualTo(200);
            assertThat(api.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
            assertThat(JsonMapper.builder().build().readTree(api.body()).path("summary").has("averageLabel")).isTrue();
            assertThat(api.body()).doesNotContain("password", "artifact", "source_record", "version");
            var historyApi = get(client, "/api/frontend/history?sort=count&page=1");
            assertThat(historyApi.statusCode()).isEqualTo(200);
            assertThat(historyApi.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
            var json = JsonMapper.builder().build().readTree(historyApi.body());
            assertThat(json.path("number").asInt()).isOne();
            assertThat(json.path("items").size()).isZero();
            assertThat(json.path("total").asLong()).isZero();
            assertThat(json.path("hasNext").asBoolean()).isFalse();
            assertThat(json.path("reactions").size()).isEqualTo(4);
            var invalid = get(client, "/api/frontend/history?from=not-a-date");
            assertThat(invalid.statusCode()).isEqualTo(400);
            assertThat(invalid.headers().firstValue("Content-Type").orElseThrow()).contains("application/json");
            assertThat(invalid.body()).contains("Filtros inválidos", "reactions").doesNotContain("stackTrace", "java.time");
            var statisticsApi = get(client, "/api/frontend/statistics?from=2026-01-01&to=2026-01-01");
            assertThat(statisticsApi.statusCode()).isEqualTo(200);
            assertThat(statisticsApi.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
            var report = JsonMapper.builder().build().readTree(statisticsApi.body());
            assertThat(report.path("summary").path("viewings").asLong()).isZero();
            assertThat(report.path("summary").path("averageLabel").asString()).isEqualTo("Sem avaliações");
            assertThat(report.path("periods").size()).isZero();
            assertThat(report.path("genres").size()).isZero();
            for (String query : List.of("from=not-a-date", "from=2026-12-31&to=2026-01-01", "to=%2B10000-01-01")) {
                var rejected = get(client, "/api/frontend/statistics?" + query);
                assertThat(rejected.statusCode()).isEqualTo(400);
                assertThat(rejected.headers().firstValue("Content-Type").orElseThrow()).contains("application/json");
                assertThat(rejected.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
                assertThat(rejected.body()).contains("Período inválido").doesNotContain("stackTrace", "java.time");
            }
        }
    }

    Filter filter(String title, String from, String to, String platform, Long min, Long max,
            String sort, int page, String minRating, String maxRating, Boolean unrated, String genre, String director) {
        return new Filter(title, from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to),
                platform, min, max, sort, page, minRating, maxRating, unrated, genre, director);
    }

    void assertHistoryParity(Filter filter) {
        var expected = history.history(filter);
        var actual = frontend.history(filter);
        assertThat(actual.total()).isEqualTo(expected.total());
        assertThat(actual.number()).isEqualTo(expected.number());
        assertThat(actual.hasNext()).isEqualTo(expected.hasNext());
        assertThat(actual.items()).containsExactlyElementsOf(expected.items().stream().map(row ->
                new FrontendHistory.Movie(row.id(), row.title(), row.year(), row.total(), row.lastDate(), row.ratingLabel())).toList());
    }

    @Test void angularHistoryPreservesIdentitiesAllReactionsZeroMissingValuesAndReadOnlyData() {
        for (String score : List.of("0", "5", "7.5", "10")) movie("Mesmo título", "2026-12-25", score);
        UUID unknown = movie("Mesmo título", "UNKNOWN", null);
        event(unknown, null);
        movie("Somente avaliado", null, "10");
        var events = jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id");
        var preferences = jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id");
        var filter = filter(null, null, null, null, null, null, "last", 0, null, null, null, null, null);
        assertHistoryParity(filter);
        var result = frontend.history(filter);
        assertThat(result.total()).isEqualTo(5);
        assertThat(result.items()).extracting(FrontendHistory.Movie::id).doesNotHaveDuplicates();
        assertThat(result.items()).extracting(FrontendHistory.Movie::ratingLabel)
                .containsExactlyInAnyOrder("Deslike", "Uma vez só", "Like", "Amei", "Sem avaliação");
        assertThat(result.items().getLast().id()).isEqualTo(unknown);
        assertThat(result.items().getLast().lastDate()).isNull();
        assertThat(result.items().getLast().year()).isNull();
        assertThat(result.items().getLast().viewings()).isEqualTo(2);
        assertThat(result.reactions()).isEqualTo(FrontendHistory.reactionOptions());
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id")).isEqualTo(events);
        assertThat(jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id")).isEqualTo(preferences);
    }

    @Test void combinedPeriodPlatformCountRatingAndMetadataFiltersMatchJavaWithoutMultiplication() {
        UUID id = movie("Sessões fictícias", "UNKNOWN", "0");
        for (String date : List.of("2026-12-01", "2026-12-25", "2026-12-26")) history.add(new ViewingForm(id,
                UUID.randomUUID(), 0L, LocalDate.parse(date), null, null, null, Precision.DATE,
                "Plataforma fictícia", Completion.INCOMPLETE, true));
        movie("Sessões fictícias", "2026-12-25", "10");
        var catalog = new CatalogRepository(jdbc);
        var now = java.time.Instant.now();
        catalog.save(new Snapshot(new Film("Q999777101", "Título fictício", null, null, null, null,
                List.of(new Named("Q123", "Mesmo gênero"), new Named("Q123", "Duplicado"), new Named("Q124", "Mesmo gênero")),
                List.of(new Named("Q456", "Direção fictícia"), new Named("Q457", "Outra direção")), 1), now, now.plusSeconds(3600)));
        catalog.associate("Q999777101", id);
        var filter = filter("Sessões", "2026-12-01", "2026-12-25", "plataforma fictícia", 2L, 2L,
                "count", 0, "0", "2,5", false, "Q123", "Q456");
        assertHistoryParity(filter);
        assertThat(frontend.history(filter).items()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(id); assertThat(row.viewings()).isEqualTo(2);
            assertThat(row.lastDate()).isEqualTo(LocalDate.of(2026, 12, 25));
            assertThat(row.ratingLabel()).isEqualTo("Deslike");
        });
        assertThat(frontend.history(filter("Sessões", null, null, null, null, null, "last", 0,
                null, null, null, "Q999", "Q456")).total()).isZero();
    }

    @Test void angularHistoryPaginatesAndOrdersExactlyLikeJavaIncludingPagesPastTheEnd() {
        for (int i = 0; i < 26; i++) {
            UUID id = movie("Filme fictício " + i, "2026-12-25", null);
            if (i % 2 == 0) event(id, LocalDate.of(2026, 12, 24));
        }
        for (String sort : List.of("last", "title", "count")) {
            for (int page = 0; page < 3; page++) {
                var filter = filter(null, null, null, null, null, null, sort, page, null, null, null, null, null);
                assertHistoryParity(filter);
                var result = frontend.history(filter);
                assertThat(result.total()).isEqualTo(26);
                assertThat(result.items()).hasSize(page == 0 ? 25 : page == 1 ? 1 : 0);
                assertThat(result.hasNext()).isEqualTo(page == 0);
            }
        }
    }

    @Test void angularHistoryKeepsUnratedDistinctFromZeroAndSupportsEmptyFilters() {
        movie("Zero", "UNKNOWN", "0");
        movie("Sem avaliação", "UNKNOWN", null);
        movie("Sem consumo", null, null);
        var unrated = filter(null, null, null, null, null, null, "last", 0, null, null, true, null, null);
        assertHistoryParity(unrated);
        assertThat(frontend.history(unrated).items()).extracting(FrontendHistory.Movie::title).containsExactly("Sem avaliação");
        var zero = filter(null, null, null, null, null, null, "last", 0, "0", "0", false, null, null);
        assertHistoryParity(zero);
        assertThat(frontend.history(zero).items()).extracting(FrontendHistory.Movie::title).containsExactly("Zero");
        var dated = filter(null, "2026-01-01", null, null, null, null, "last", 0, null, null, null, null, null);
        assertHistoryParity(dated);
        assertThat(frontend.history(dated).items()).isEmpty();
        var missing = filter("Não existe", null, null, null, null, null, "last", 0, null, null, null, null, null);
        assertHistoryParity(missing);
        assertThat(frontend.history(missing).total()).isZero();
    }

    @Test void angularHistoryRejectsInvalidRangesOrderingIdentityAndUnratedCombinations() {
        for (Filter invalid : List.of(
                filter(null, null, null, null, null, null, "unknown", 0, null, null, null, null, null),
                filter(null, null, null, null, null, null, "last", -1, null, null, null, null, null),
                filter(null, "2026-12-25", "2026-01-01", null, null, null, "last", 0, null, null, null, null, null),
                filter(null, null, null, null, 2L, 1L, "last", 0, null, null, null, null, null),
                filter(null, null, null, null, -1L, null, "last", 0, null, null, null, null, null),
                filter(null, null, null, null, null, null, "last", 0, "10", "0", null, null, null),
                filter(null, null, null, null, null, null, "last", 0, "0", null, true, null, null),
                filter(null, null, null, null, null, null, "last", 0, null, null, null, "Q0", null))) {
            assertThatThrownBy(() -> frontend.history(invalid)).isInstanceOfSatisfying(HistoryProblem.class,
                    problem -> assertThat(problem.status()).isEqualTo(400));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void angularHistoryUsesOneReadOnlyRepeatableSnapshotBeforeDelegatingToJava() throws Exception {
        UUID id = movie("Antes da edição", "2026-12-25", "0");
        var read = new CountDownLatch(1); var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isOne();
            read.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(history).history(any());
        var filter = filter(null, null, null, null, null, null, "last", 0, null, null, null, null, null);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var request = executor.submit(() -> frontend.history(filter));
            try {
                assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();
                ratings.save(id, "10", 1L);
                jdbc.update("UPDATE movie SET user_title = 'Depois da edição' WHERE id = ?", id);
                movie("Novo filme", "2026-12-25", null);
            } finally { resume.countDown(); }
            var result = request.get(10, TimeUnit.SECONDS);
            assertThat(result.total()).isOne();
            assertThat(result.items()).singleElement().satisfies(row -> {
                assertThat(row.title()).isEqualTo("Antes da edição");
                assertThat(row.ratingLabel()).isEqualTo("Deslike");
            });
            reset(history);
            assertThat(frontend.history(filter).total()).isEqualTo(2);
            assertThat(frontend.history(filter).items()).extracting(FrontendHistory.Movie::ratingLabel).contains("Amei");
        } finally {
            reset(history);
            jdbc.execute("TRUNCATE movie CASCADE");
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void dashboardUsesOneReadOnlyRepeatableSnapshotDuringAConcurrentEdit() throws Exception {
        UUID id = movie("Antes da alteração", "2026-12-25", "0");
        var read = new CountDownLatch(1); var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            var result = invocation.callRealMethod();
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            read.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return result;
        }).when(statistics).report(any());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var request = executor.submit(frontend::overview);
            try {
                assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();
                ratings.save(id, "10", 1L);
                jdbc.update("UPDATE movie SET user_title = 'Depois da alteração' WHERE id = ?", id);
            } finally { resume.countDown(); }
            var result = request.get(10, TimeUnit.SECONDS);
            assertThat(result.summary().averageLabel()).isEqualTo("0,00");
            assertThat(result.recent().getFirst().ratingLabel()).isEqualTo("Deslike");
            assertThat(result.recent().getFirst().title()).isEqualTo("Antes da alteração");
        } finally {
            reset(statistics);
            jdbc.execute("TRUNCATE movie CASCADE");
        }
    }

    StatisticsData.Filter dates(String from, String to) {
        return new StatisticsData.Filter(from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to));
    }

    void assertStatisticsParity(StatisticsData.Filter filter) {
        var expected = statistics.report(filter);
        var actual = frontend.statistics(filter);
        var summary = expected.summary();
        assertThat(actual.summary()).isEqualTo(new FrontendStatistics.Summary(summary.films(), summary.viewings(),
                summary.ratedFilms(), summary.averageLabel(), summary.undatedViewings()));
        assertThat(actual.periods()).containsExactlyElementsOf(expected.periods().stream().map(row ->
                new FrontendStatistics.Period(row.year(), row.films(), row.viewings())).toList());
        assertThat(actual.genres()).containsExactlyElementsOf(expected.genres().stream().map(row ->
                new FrontendStatistics.Genre(row.id(), row.label(), row.films(), row.viewings())).toList());
        assertThat(actual.generatedAt()).isNotNull();
    }

    @Test void angularStatisticsMatchesJavaForInclusiveOneSidedAndEmptyPeriodsWithNoWrites() {
        UUID zero = movie("Homônimo fictício", "2025-12-31", "0");
        event(zero, LocalDate.of(2026, 1, 1)); event(zero, null);
        movie("Homônimo fictício", "2026-01-02", "10");
        movie("Sem avaliação", "UNKNOWN", null);
        movie("Somente avaliado", null, "10");
        var events = jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id");
        var preferences = jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id");
        for (var filter : List.of(dates(null, null), dates("2026-01-01", "2026-01-02"),
                dates("2026-01-01", "2026-01-01"), dates(null, "2025-12-31"),
                dates("2026-01-02", null), dates("2027-01-01", null))) assertStatisticsParity(filter);
        assertThat(frontend.statistics(dates(null, null)).summary())
                .isEqualTo(new FrontendStatistics.Summary(3, 5, 2, "5,00", 2));
        assertThat(frontend.statistics(dates("2026-01-01", "2026-01-02")).summary())
                .isEqualTo(new FrontendStatistics.Summary(2, 2, 2, "5,00", 2));
        assertThat(frontend.statistics(dates("2026-01-01", "2026-01-01")).summary().averageLabel()).isEqualTo("0,00");
        assertThat(frontend.statistics(dates(null, null)).periods()).containsExactly(
                new FrontendStatistics.Period(2026, 2, 2), new FrontendStatistics.Period(2025, 1, 1));
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id")).isEqualTo(events);
        assertThat(jdbc.queryForList("SELECT * FROM personal_rating ORDER BY movie_id")).isEqualTo(preferences);
    }

    @Test void angularStatisticsPreservesLocalOldGenreIdentitiesDuplicatesUnknownsAndOverlap() {
        UUID first = movie("Fictício", "2026-01-01", null);
        event(first, LocalDate.of(2026, 1, 1));
        movie("Sem gênero", "UNKNOWN", null);
        var catalog = new CatalogRepository(jdbc);
        var old = java.time.Instant.parse("2025-01-01T00:00:00Z");
        catalog.save(new Snapshot(new Film("Q999777102", "Título fictício", null, null, null, null,
                List.of(new Named("Q123", "Mesmo nome"), new Named("Q123", "Mesmo nome"),
                        new Named("Q124", "Mesmo nome"), new Named("Q125", null)), List.of(), 1), old, old.plusSeconds(1)));
        catalog.associate("Q999777102", first);
        var metadata = jdbc.queryForList("SELECT * FROM catalog_metadata ORDER BY external_id");
        assertStatisticsParity(dates(null, null));
        assertThat(frontend.statistics(dates(null, null)).genres()).containsExactly(
                new FrontendStatistics.Genre("Q123", "Mesmo nome", 1, 2),
                new FrontendStatistics.Genre("Q124", "Mesmo nome", 1, 2),
                new FrontendStatistics.Genre("Q125", null, 1, 2),
                new FrontendStatistics.Genre(null, null, 1, 1));
        assertThat(jdbc.queryForList("SELECT * FROM catalog_metadata ORDER BY external_id")).isEqualTo(metadata);
    }

    @Test void angularStatisticsKeepsMissingRatingsDistinctFromZeroAndReflectsEditsAndDeletions() {
        UUID id = movie("Somente avaliado", null, "10");
        var empty = frontend.statistics(dates(null, null));
        assertThat(empty.summary()).isEqualTo(new FrontendStatistics.Summary(0, 0, 0, "Sem avaliações", 0));
        assertThat(empty.periods()).isEmpty(); assertThat(empty.genres()).isEmpty();
        UUID unrated = movie("Sem avaliação", "UNKNOWN", null);
        assertThat(frontend.statistics(dates(null, null)).summary().averageLabel()).isEqualTo("Sem avaliações");
        ratings.save(unrated, "0", 0L);
        assertThat(frontend.statistics(dates(null, null)).summary().averageLabel()).isEqualTo("0,00");
        event(id, LocalDate.of(2026, 1, 1));
        assertThat(frontend.statistics(dates(null, null)).summary().averageLabel()).isEqualTo("5,00");
        ratings.save(unrated, "10", ratings.rating(unrated).version());
        assertThat(frontend.statistics(dates(null, null)).summary().averageLabel()).isEqualTo("10,00");
        var activity = history.viewings(unrated, 0).items().getFirst();
        history.delete(activity.id(), activity.version(), true);
        assertStatisticsParity(dates(null, null));
        assertThat(frontend.statistics(dates(null, null)).summary().viewings()).isOne();
        assertThat(ratings.rating(unrated).scoreTenths()).isEqualTo(100);
    }

    @Test void angularStatisticsDelegatesInvalidPeriodsToTheExistingJavaValidation() {
        for (var invalid : List.of(dates("2026-12-31", "2026-01-01"),
                dates("0000-01-01", null), dates(null, "+10000-01-01"))) {
            assertThatThrownBy(() -> frontend.statistics(invalid)).isInstanceOfSatisfying(HistoryProblem.class,
                    problem -> assertThat(problem.status()).isEqualTo(400));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void angularStatisticsDelegatesInsideOneReadOnlySnapshotDuringConcurrentChanges() throws Exception {
        UUID id = movie("Antes", "2026-01-01", "0");
        var read = new CountDownLatch(1); var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isOne();
            read.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return invocation.callRealMethod();
        }).when(statistics).report(any());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var request = executor.submit(() -> frontend.statistics(dates(null, null)));
            try {
                assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();
                ratings.save(id, "10", ratings.rating(id).version());
                movie("Depois", "2025-01-01", null);
            } finally { resume.countDown(); }
            var result = request.get(10, TimeUnit.SECONDS);
            assertThat(result.summary()).isEqualTo(new FrontendStatistics.Summary(1, 1, 1, "0,00", 0));
            assertThat(result.periods()).containsExactly(new FrontendStatistics.Period(2026, 1, 1));
            assertThat(result.genres()).containsExactly(new FrontendStatistics.Genre(null, null, 1, 1));
            reset(statistics);
            var next = frontend.statistics(dates(null, null));
            assertThat(next.summary()).isEqualTo(new FrontendStatistics.Summary(2, 2, 1, "10,00", 0));
            assertThat(next.periods()).hasSize(2);
        } finally {
            reset(statistics);
            jdbc.execute("TRUNCATE movie CASCADE");
        }
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

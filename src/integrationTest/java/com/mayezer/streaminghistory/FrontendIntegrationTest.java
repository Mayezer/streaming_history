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
import com.mayezer.streaminghistory.history.HistoryService;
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
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean StatisticsService statistics;
    @Value("${local.server.port}") int port;

    @BeforeEach void isolate() {
        reset(statistics);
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

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }
}

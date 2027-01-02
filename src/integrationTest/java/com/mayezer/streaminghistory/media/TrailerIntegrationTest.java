package com.mayezer.streaminghistory.media;

import java.net.URI;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.portability.DataService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class TrailerIntegrationTest {
    static final UUID FIRST = UUID.fromString("18000000-0000-0000-0000-000000000001"), SECOND = UUID.fromString("18000000-0000-0000-0000-000000000002");
    @Autowired JdbcTemplate jdbc;
    @Autowired TrailerRepository repository;
    @Autowired TrailerService service;
    @Autowired CatalogRepository catalog;
    @Autowired CatalogIngestionRepository ingestion;
    @Autowired DataService data;
    @Value("${local.server.port}") int port;
    final TrailerRepository.Link link = new TrailerRepository.Link("abcdefghijk", "Fictional trailer", "Fictional publisher", "en", "TRAILER", null, Instant.parse("2026-12-01T12:00:00Z"));
    @BeforeEach @AfterEach void clean() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE movie, catalog_metadata CASCADE");
    }
    void seed() {
        for (int i = 1; i <= 2; i++) {
            UUID id = i == 1 ? FIRST : SECOND;
            jdbc.update("INSERT INTO movie(id,user_title) VALUES (?, 'Título pessoal')", id);
            jdbc.update("INSERT INTO movie_external_identity VALUES (?, 'WIKIDATA', 'MOVIE', ?)", id, "Q990080" + i);
            var film = new CatalogData.Film("Q990080" + i, "Filme fictício", null, 1998 + i, null, null, List.of(), List.of(), 1,
                    new CatalogData.ProductionCountries(List.of("Q155"), true));
            catalog.save(new CatalogData.Snapshot(film, Instant.now(), Instant.now().plusSeconds(3600)));
        }
        jdbc.update("INSERT INTO personal_rating(movie_id,score_tenths,version) VALUES (?,0,0)", FIRST);
    }
    TrailerImport.Entry entry(UUID id, String source, int year) { return new TrailerImport.Entry(id, source, "Filme fictício", year, link); }
    TrailerImport.Result run(List<TrailerImport.Entry> entries, boolean apply) {
        return TrailerImport.run(jdbc, new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())), entries, apply);
    }
    @Test void dryRunDoesNotWriteAndApplyIncludesZeroRatingsIdempotently() {
        seed(); var entries = List.of(entry(FIRST, "Q9900801", 1999));
        assertThat(run(entries, false)).isEqualTo(new TrailerImport.Result(1, 0)); assertThat(repository.find(FIRST)).isEmpty();
        assertThat(run(entries, true)).isEqualTo(new TrailerImport.Result(1, 1)); run(entries, true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM film_trailer", Long.class)).isEqualTo(1);
        assertThat(service.local(FIRST.toString()).trailer()).isEqualTo(link);
        assertThat(service.local("Q9900801")).isEqualTo(service.local(FIRST.toString()));
        assertThat(jdbc.queryForObject("SELECT score_tenths FROM personal_rating WHERE movie_id = ?", Integer.class, FIRST)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT user_title FROM movie WHERE id = ?", String.class, FIRST)).isEqualTo("Título pessoal");
    }
    @Test void validatesEveryEntryBeforeWritingAndRejectsUnratedHomonymOrChangedIdentity() {
        seed();
        for (var bad : List.of(entry(SECOND, "Q9900802", 2000), entry(FIRST, "Q9900802", 1999), entry(FIRST, "Q9900801", 2000))) {
            assertThatThrownBy(() -> run(List.of(entry(FIRST, "Q9900801", 1999), bad), true)).isInstanceOf(IllegalArgumentException.class);
            assertThat(repository.find(FIRST)).isEmpty();
        }
    }
    @Test void removalOfRatingHidesPriorLinkAndOlderReviewCannotOverwriteNewerOne() {
        seed(); run(List.of(entry(FIRST, "Q9900801", 1999)), true);
        var older = new TrailerRepository.Link("zyxwvutsrqp", "Older", "Publisher", "pt", "TEASER", true, link.checkedAt().minusSeconds(60));
        assertThat(run(List.of(new TrailerImport.Entry(FIRST, "Q9900801", "Filme fictício", 1999, older)), true))
                .isEqualTo(new TrailerImport.Result(1, 0));
        assertThat(repository.find(FIRST).orElseThrow()).isEqualTo(link);
        assertThat(ingestion.coverage().withTrailer()).isEqualTo(1);
        jdbc.update("DELETE FROM personal_rating WHERE movie_id = ?", FIRST);
        assertThat(ingestion.coverage().withTrailer()).isZero();
        assertThat(service.local(FIRST.toString()).state()).isEqualTo("UNRATED");
        assertThat(service.local(FIRST.toString()).trailer()).isNull();
    }
    @Test void invalidAndUnknownReferencesUseTheFrontendErrorContract() throws Exception {
        var client = HttpClient.newHttpClient();
        var cases = Map.of("bad", 400, "18000000-0-0-0-1", 400, FIRST.toString(), 404, "Q9900802", 404);
        for (var item : cases.entrySet()) {
            var uri = URI.create("http://127.0.0.1:" + port + "/api/frontend/trailers/" + item.getKey());
            var response = client.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(item.getKey()).isEqualTo(item.getValue());
            assertThat(response.body()).contains("\"message\"", "\"reference\"").doesNotContain("Exception", "stackTrace");
        }
    }
    @Test void localHttpHasNarrowFramePolicyAndNeverOffersAWriteRoute() throws Exception {
        seed(); run(List.of(entry(FIRST, "Q9900801", 1999)), true);
        var client = HttpClient.newHttpClient(); var uri = URI.create("http://127.0.0.1:" + port + "/api/frontend/trailers/" + FIRST);
        var response = client.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("abcdefghijk", "Fictional publisher");
        assertThat(response.headers().firstValue("Content-Security-Policy").orElseThrow())
                .contains("frame-src https://www.youtube-nocookie.com", "frame-ancestors 'none'").doesNotContain("unsafe-", "*", "youtube.com;");
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(response.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        assertThat(client.send(HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }
    @Test void trailersAreExcludedFromPortableExportAndGuardOccupiedRestoration() {
        seed(); var before = data.export(); run(List.of(entry(FIRST, "Q9900801", 1999)), true);
        assertThat(new String(data.export(), java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("abcdefghijk", "Fictional publisher", "film_trailer");
        jdbc.execute("TRUNCATE catalog_metadata CASCADE");
        assertThatThrownBy(() -> data.restore(before)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(409));
    }
    @Test void databaseRejectsUnsafeIdsAndKeepsHomonymsSeparate() {
        seed(); run(List.of(entry(FIRST, "Q9900801", 1999)), true);
        assertThat(service.local(SECOND.toString()).trailer()).isNull();
        assertThatThrownBy(() -> jdbc.update("UPDATE film_trailer SET video_id = 'https://evil.invalid'"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("DELETE FROM movie_external_identity WHERE movie_id = ?", SECOND);
        jdbc.update("DELETE FROM movie WHERE id = ?", SECOND);
        assertThat(repository.find(FIRST)).isPresent();
    }
}

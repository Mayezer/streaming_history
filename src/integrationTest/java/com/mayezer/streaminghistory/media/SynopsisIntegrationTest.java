package com.mayezer.streaminghistory.media;

import java.net.*;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.portability.DataService;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=true", "media.synopses.enabled=true", "availability.api-key="})
class SynopsisIntegrationTest {
    static final String ID = "Q9900701", MOVIE = "17000000-0000-0000-0000-000000000001", BASE = "/api/frontend/synopses/";
    @Autowired SynopsisService service;
    @Autowired SynopsisRepository repository;
    @Autowired CatalogRepository catalog;
    @Autowired CatalogIngestionRepository ingestion;
    @Autowired DataService data;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean WikidataClient wikidata;
    @MockitoBean WikipediaSynopsisClient wikipedia;
    @MockitoBean PosterService posters;
    @Value("${local.server.port}") int port;
    final JsonMapper json = new JsonMapper();
    final WikidataClient.WikipediaPage article = new WikidataClient.WikipediaPage("pt", "Filme fictício");
    final WikipediaSynopsisClient.Synopsis source = new WikipediaSynopsisClient.Synopsis("Enredo inteiramente fictício.\n\nUma viagem de teste.", "pt", "Filme fictício", 123);

    @BeforeEach @AfterEach void clean() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE film_synopsis, movie, catalog_metadata CASCADE"); reset(wikidata, wikipedia, posters);
    }
    void seed() throws Exception {
        var film = new Film(ID,"Filme fictício",null,1999,null,"Descrição curta separada.",List.of(),List.of(),1,
                new ProductionCountries(List.of("Q155"), true));
        catalog.save(new Snapshot(film,Instant.now(),Instant.now().plusSeconds(3600)));
        jdbc.update("INSERT INTO movie(id, user_title) VALUES (?::uuid, 'Título pessoal')", MOVIE);
        jdbc.update("INSERT INTO movie_external_identity VALUES (?::uuid, 'WIKIDATA', 'MOVIE', ?)", MOVIE, ID);
        when(wikidata.wikipediaPages(ID)).thenReturn(List.of(article));
        when(wikipedia.fetch(ID, article)).thenReturn(Optional.of(source)); when(wikidata.detail(ID)).thenReturn(film);
    }
    HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build(); }
    HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void explicitMetadataRefreshPersistsSynopsisAndOrdinaryReadsNeverFetch() throws Exception {
        seed(); var client = client();
        assertThat(json.readTree(get(client,BASE+ID).body()).path("state").asString()).isEqualTo("UNKNOWN");
        verifyNoInteractions(wikidata, wikipedia, posters);
        var form = get(client, "/api/frontend/catalog/"+ID);
        String token = json.readTree(form.body()).at("/csrf/token").asString();
        var uri = URI.create("http://127.0.0.1:"+port+"/api/frontend/catalog/"+ID+"/refresh");
        assertThat(client.send(HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        var response = client.send(HttpRequest.newBuilder(uri).header("X-CSRF-TOKEN",token).header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200); clearInvocations(wikidata, wikipedia, posters);
        var local = get(client,BASE+MOVIE);
        assertThat(json.readTree(local.body()).path("text").asString()).isEqualTo(source.text());
        assertThat(local.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(local.headers().firstValue("Content-Security-Policy").orElse("")).doesNotContain("wikipedia", "unsafe-");
        assertThat(get(client,BASE+ID).body()).isEqualTo(local.body()); verifyNoInteractions(wikidata, wikipedia, posters);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT user_title FROM movie WHERE id = ?::uuid", String.class, MOVIE)).isEqualTo("Título pessoal");
    }
    @Test void rereadsPersistedDataAndFailedRefreshPreservesOriginalTextAndDates() throws Exception {
        seed(); var first = service.refresh(ID);
        jdbc.update("UPDATE film_synopsis SET attempted_at = now() - interval '2 minutes'");
        when(wikipedia.fetch(ID, article)).thenThrow(new java.io.IOException("Unavailable"));
        var next = service.refresh(ID); assertThat(next.state()).isEqualTo("UNAVAILABLE");
        assertThat(next.text()).isEqualTo(first.text()); assertThat(next.fetchedAt()).isEqualTo(first.fetchedAt()); assertThat(next.stale()).isTrue();
        assertThat(repository.find(ID).orElseThrow().synopsis().text()).isEqualTo(first.text());
        assertThat(ingestion.coverage().withSynopsis()).isEqualTo(1);
        assertThatThrownBy(() -> service.refresh(ID)).isInstanceOfSatisfying(HistoryProblem.class,p -> assertThat(p.status()).isEqualTo(429));
    }
    @Test void missingAndRevokedPermissionClearObsoleteCopy() throws Exception {
        seed(); service.refresh(ID);
        jdbc.update("UPDATE film_synopsis SET attempted_at = now() - interval '2 minutes'");
        when(wikipedia.fetch(ID, article)).thenThrow(new WikipediaSynopsisClient.Unlicensed());
        var revoked = service.refresh(ID); assertThat(revoked.text()).isNull(); assertThat(revoked.state()).isEqualTo("UNLICENSED");
        assertThat(ingestion.coverage().withSynopsis()).isZero();
        jdbc.update("UPDATE film_synopsis SET attempted_at = now() - interval '2 minutes'");
        doReturn(Optional.empty()).when(wikipedia).fetch(ID, article);
        assertThat(service.refresh(ID).state()).isEqualTo("MISSING");
    }
    @Test void synopsisStaysOutsidePersonalExportsAndPreventsOccupiedRestoration() throws Exception {
        seed(); var before = data.export(); service.refresh(ID);
        assertThat(new String(data.export(),java.nio.charset.StandardCharsets.UTF_8)).doesNotContain(source.text(), "film_synopsis", "wikipedia.org", "CC BY-SA");
        jdbc.execute("TRUNCATE movie, catalog_metadata CASCADE");
        assertThatThrownBy(() -> data.restore(before)).isInstanceOfSatisfying(HistoryProblem.class,p -> assertThat(p.status()).isEqualTo(409));
    }
    @Test void identityValidationAndDatabaseConstraintsRejectInvalidStates() throws Exception {
        seed(); service.refresh(ID);
        assertThat(get(client(), BASE+"bad-id").statusCode()).isEqualTo(400);
        assertThat(get(client(), BASE+"Q9900702").statusCode()).isEqualTo(404);
        assertThatThrownBy(() -> jdbc.update("UPDATE film_synopsis SET language = 'xx'"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE film_synopsis SET source_revision = NULL"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.update("UPDATE film_synopsis SET expires_at = now() - interval '1 day', fetched_at = now() - interval '2 days'");
        assertThat(service.local(ID).stale()).isTrue();
    }
}

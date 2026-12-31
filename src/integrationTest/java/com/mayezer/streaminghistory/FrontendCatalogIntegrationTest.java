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
import com.mayezer.streaminghistory.frontend.*;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.availability.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.ratings.*;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;
import static com.mayezer.streaminghistory.history.HistoryData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=true", "availability.api-key="})
class FrontendCatalogIntegrationTest {
    static final String ID = "Q9997761", BASE = "/api/frontend/catalog/", REVISION = "9007199254740993";
    static final Film FILM = new Film(ID, "Homônimo fictício", null, null, null, "<script>descrição</script>",
            List.of(new Named("Q9997763", null)), List.of(), Long.parseLong(REVISION));
    static final FrontendMovie.Csrf CSRF = new FrontendMovie.Csrf("X-CSRF-TOKEN", "fictional");
    @Autowired FrontendCatalogService forms;
    @Autowired CatalogService catalog;
    @Autowired CatalogRepository metadata;
    @Autowired AvailabilityService availability;
    @Autowired AvailabilityRepository offers;
    @Autowired HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean WikidataClient wikidata;
    @MockitoBean StreamingAvailabilityClient provider;
    @Value("${local.server.port}") int port;
    final JsonMapper json = new JsonMapper();

    @BeforeEach void isolate() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        clear(); when(provider.enabled()).thenReturn(true); when(wikidata.retryAt()).thenReturn(Instant.MIN);
    }
    @AfterEach void clear() {
        reset(wikidata, provider);
        jdbc.execute("TRUNCATE movie, catalog_metadata, watch_availability, candidate_refresh, catalog_ingestion_run, recommendation_model CASCADE");
        jdbc.update("UPDATE recommendation_learning SET enabled = false WHERE singleton");
    }
    void seed() { seed(FILM, Instant.now()); }
    void seed(Film film, Instant date) { metadata.save(new Snapshot(film, date, date.plusSeconds(86400))); }
    void problem(int status, Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(HistoryProblem.class, error -> assertThat(error.status()).isEqualTo(status));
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
    @Test void localReadsPreserveExpiredAndMissingMetadataWithoutWritingOrFetching() throws Exception {
        var client = client(); UUID local = history.createMovie("Meu título pessoal", 2025);
        assertThat(forms.movie(local, CSRF).id()).isNull();
        seed(FILM, Instant.now().minusSeconds(172800));
        catalog.selectReviewed(ID, local, true, Long.parseLong(REVISION));
        var before = jdbc.queryForList("SELECT * FROM catalog_metadata");
        var detail = forms.movie(local, CSRF);
        assertThat(detail.metadata().stale()).isTrue(); assertThat(detail.metadata().revision()).isEqualTo(REVISION);
        assertThat(detail.target().title()).isEqualTo("Meu título pessoal");
        assertThat(detail.metadata().year()).isNull(); assertThat(detail.metadata().genres().getFirst().label()).isNull();
        assertThat(get(client, BASE + ID + "?refresh=true").statusCode()).isEqualTo(200);
        assertThat(get(client, BASE + "Q9997762").statusCode()).isEqualTo(200);
        assertThat(forms.detail("Q9997762", null, CSRF, null).metadata()).isNull();
        assertThat(jdbc.queryForList("SELECT * FROM catalog_metadata")).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event", Long.class)).isZero();
        verifyNoInteractions(wikidata); verify(provider, never()).lookup(any());
    }
    @Test void explicitSearchUsesSameJavaCacheAndYearFilterAndKeepsHomonymIdentitiesWithoutConsumption() throws Exception {
        String title = "Busca fictícia " + UUID.randomUUID();
        var other = new Film("Q9997762", FILM.title(), null, 2026, null, null, List.of(), List.of(), 4);
        when(wikidata.search(title, 0)).thenAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new WikidataClient.Search(List.of(FILM, other), true);
        });
        var client = client(); String token = token(client, BASE + "search");
        String body = "title=" + URLEncoder.encode(title, java.nio.charset.StandardCharsets.UTF_8);
        var response = post(client, BASE + "search", token, body);
        assertThat(response.statusCode()).isEqualTo(200);
        var results = json.readTree(response.body());
        assertThat(results.path("items").size()).isEqualTo(2);
        assertThat(results.path("items").get(0).path("revision").asText()).isEqualTo(REVISION);
        assertThat(results.path("items").get(1).path("id").asText()).isEqualTo(other.id());
        assertThat(post(client, BASE + "search", token, body).statusCode()).isEqualTo(200);
        verify(wikidata, times(1)).search(title, 0);
        when(wikidata.search(title, 1)).thenReturn(new WikidataClient.Search(List.of(FILM, other), false));
        var filtered = post(client, BASE + "search", token, body + "&year=2026&page=1");
        assertThat(json.readTree(filtered.body()).path("items").size()).isOne();
        var local = get(client, BASE + "search?" + body + "&year=2026&page=1");
        assertThat(json.readTree(local.body()).path("consulted").asBoolean()).isTrue();
        assertThat(post(client, BASE + "search", token, body + "&page=100").statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        verify(wikidata, times(1)).search(title, 1); verifyNoMoreInteractions(wikidata);
    }
    @Test void explicitRefreshPreservesPriorSnapshotOnFailureAndNeverChangesPersonalData() throws Exception {
        seed(); UUID local = history.createMovie("Pessoal", null); catalog.selectReviewed(ID, local, true, FILM.revision());
        var before = metadata.snapshot(ID).orElseThrow();
        when(wikidata.detail(ID)).thenThrow(new HistoryProblem(503, "Falha de fonte fictícia"));
        var client = client(); String token = token(client, BASE + ID);
        var response = post(client, BASE + ID + "/refresh", token, "movieId=" + local);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("warning").asText()).contains("preservados");
        assertThat(metadata.snapshot(ID).orElseThrow()).isEqualTo(before);
        assertThat(history.movie(local).title()).isEqualTo("Pessoal"); assertThat(history.summary(local).total()).isZero();
        verify(wikidata).detail(ID);
    }
    @Test void reviewedSelectionPreservesPersonalFieldsZeroRatingAndAllSessionsAndIsIdempotent() throws Exception {
        seed(); UUID local = history.createMovie("Título pessoal", 2025); ratings.save(local, "0", 0L);
        history.add(new ViewingForm(local, UUID.randomUUID(), 0L, null, null, null, null, Precision.UNKNOWN, null, Completion.UNKNOWN, true));
        var before = jdbc.queryForList("SELECT * FROM viewing_event");
        var rating = ratings.rating(local); var client = client(); String token = token(client, BASE + ID);
        String body = "confirmed=true&revision=" + REVISION + "&movieId=" + local;
        assertThat(post(client, BASE + ID + "/select", token, "revision=" + REVISION).statusCode()).isEqualTo(422);
        var response = post(client, BASE + ID + "/select", token, body);
        assertThat(response.statusCode()).isEqualTo(200); assertThat(json.readTree(response.body()).path("movieId").asText()).isEqualTo(local.toString());
        assertThat(post(client, BASE + ID + "/select", token, body).statusCode()).isEqualTo(200);
        assertThat(history.movie(local).title()).isEqualTo("Título pessoal"); assertThat(history.movie(local).year()).isEqualTo(2025);
        assertThat(ratings.rating(local)).isEqualTo(rating); assertThat(jdbc.queryForList("SELECT * FROM viewing_event")).isEqualTo(before);
        verifyNoInteractions(wikidata);
    }
    @Test void changedRevisionRejectsBeforeCreatingMovieAndConflictingIdentityNeverMergesWorks() throws Exception {
        seed(); var client = client(); String token = token(client, BASE + ID);
        var newer = new Film(ID, FILM.title(), null, null, null, null, List.of(), List.of(), FILM.revision() + 1);
        seed(newer, Instant.now().plusSeconds(1));
        assertThat(post(client, BASE + ID + "/select", token, "confirmed=true&revision=" + REVISION).statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        UUID one = history.createMovie("Homônimo", null), two = history.createMovie("Homônimo", null);
        catalog.selectReviewed(ID, one, true, newer.revision());
        problem(409, () -> catalog.selectReviewed(ID, two, true, newer.revision()));
        assertThat(metadata.localId(ID)).contains(one); assertThat(history.movie(two).id()).isEqualTo(two);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isEqualTo(2);
    }
    @Test void concurrentReviewedSelectionSerializesIdentityAndKeepsDistinctTargets() throws Exception {
        seed(); UUID one = history.createMovie("Homônimo", null), two = history.createMovie("Homônimo", null);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = List.of(one, two).stream().map(id -> executor.submit(() -> {
                start.await(); try { catalog.selectReviewed(ID, id, true, FILM.revision()); return 200; }
                catch (HistoryProblem conflict) { return conflict.status(); }
            })).toList(); start.countDown();
            assertThat(List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie_external_identity", Long.class)).isOne();
        verifyNoInteractions(wikidata);
    }
    @Test void availabilityReadsOnlyCacheAndExplicitLookupKeepsOldOffersOnFailureAndRespectsCooldown() throws Exception {
        seed(); Instant old = Instant.now().minusSeconds(172800);
        var offer = new Offer("Serviço fictício", Modality.ADDON, "Canal fictício", "https://example.com/watch", null);
        offers.save(ID, new Entry(new Result("tt9997761", List.of(offer)), old, old.plusSeconds(86400), old, null));
        var client = client(); String path = "/api/frontend/recommendations/" + ID + "/availability";
        String token = token(client, path); var before = forms.availability(ID, CSRF);
        assertThat(before.stale()).isTrue(); assertThat(before.offers().getFirst().modality()).isEqualTo("Assinatura adicional");
        verifyNoInteractions(wikidata); verify(provider, never()).lookup(any());
        when(wikidata.imdbId(ID)).thenReturn(Optional.of("tt9997761"));
        when(provider.lookup("tt9997761")).thenThrow(new HistoryProblem(503, "Fonte indisponível fictícia"));
        var response = post(client, path, token, ""); assertThat(response.statusCode()).isEqualTo(200);
        var failed = forms.availability(ID, CSRF);
        assertThat(failed.warning()).contains("falhou"); assertThat(failed.stale()).isTrue();
        assertThat(failed.offers()).isEqualTo(before.offers()); assertThat(failed.fetchedAt()).isEqualTo(before.fetchedAt());
        assertThat(post(client, path, token, "").statusCode()).isEqualTo(200);
        verify(provider, times(1)).lookup("tt9997761"); verify(wikidata, times(1)).imdbId(ID);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
    }
    @Test void availabilityDistinguishesUnknownIdentityNoOffersAndSafeLinksWithoutInventingData() throws Exception {
        seed(); String path = "/api/frontend/recommendations/" + ID + "/availability"; var client = client(); String token = token(client, path);
        assertThat(forms.availability(ID, CSRF).known()).isFalse();
        when(wikidata.imdbId(ID)).thenReturn(Optional.empty());
        assertThat(post(client, path, token, "").statusCode()).isEqualTo(200);
        assertThat(forms.availability(ID, CSRF).known()).isTrue(); assertThat(forms.availability(ID, CSRF).identityKnown()).isFalse();
        verify(provider, never()).lookup(any());
        Instant now = Instant.now();
        offers.save(ID, new Entry(new Result("tt9997761", List.of()), now, now.plusSeconds(86400), now, null));
        assertThat(forms.availability(ID, CSRF).identityKnown()).isTrue(); assertThat(forms.availability(ID, CSRF).offers()).isEmpty();
        offers.save(ID, new Entry(new Result("tt9997761", List.of(new Offer("Serviço", Modality.FREE, null, "javascript:alert(1)", null))),
                now, now.plusSeconds(86400), now.plusSeconds(1), null));
        assertThat(forms.availability(ID, CSRF).offers().getFirst().link()).isNull();
    }
    @Test void realSessionCsrfRejectsMissingOrOtherSessionTokensBeforeSourceOrIdentityChanges() throws Exception {
        seed(); var client = client(); String token = token(client, BASE + ID); String body = "confirmed=true&revision=" + REVISION;
        assertThat(post(client, BASE + ID + "/select", null, body).statusCode()).isEqualTo(403);
        assertThat(post(client(), BASE + ID + "/select", token, body).statusCode()).isEqualTo(403);
        assertThat(post(client, BASE + "search", null, "title=Ficticio").statusCode()).isEqualTo(403);
        assertThat(post(client, BASE + ID + "/refresh", null, "").statusCode()).isEqualTo(403);
        assertThat(post(client, "/api/frontend/recommendations/" + ID + "/availability", null, "").statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        verifyNoInteractions(wikidata); verify(provider, never()).lookup(any());
    }
    @Test void explicitPoolRefreshDelegatesExistingLimitsAndPreservesPriorPoolOnFailureWithoutConsumption() throws Exception {
        var client = client(); String path = BASE + "update", token = token(client, path);
        assertThat(forms.pool(CSRF).total()).isZero(); verifyNoInteractions(wikidata);
        when(wikidata.discoverBatch("ALL", 0)).thenAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new WikidataClient.DiscoveryPage(List.of(ID), List.of(new Film(ID, FILM.title(), null, 2026, null, null, List.of(), List.of(), Long.parseLong(REVISION), new ProductionCountries(List.of("Q155"), true))), null);
        });
        assertThat(post(client, path, null, "").statusCode()).isEqualTo(403);
        assertThat(post(client, path, token, "").statusCode()).isEqualTo(200);
        assertThat(forms.pool(CSRF).total()).isOne(); assertThat(forms.pool(CSRF).failed()).isFalse();
        var before = metadata.snapshot(ID).orElseThrow();
        jdbc.update("UPDATE candidate_refresh SET attempted_at = attempted_at - interval '2 minutes'");
        when(wikidata.discoverBatch("ALL", 0)).thenThrow(new HistoryProblem(503, "Fonte indisponível fictícia"));
        assertThat(post(client, path, token, "restart=true").statusCode()).isEqualTo(200);
        assertThat(forms.pool(CSRF).failed()).isTrue(); assertThat(forms.pool(CSRF).total()).isOne();
        assertThat(metadata.snapshot(ID).orElseThrow()).isEqualTo(before);
        assertThat(post(client, path, token, "").statusCode()).isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isZero();
        verify(wikidata, times(2)).discoverBatch("ALL", 0); verify(wikidata).retryAt(); verifyNoMoreInteractions(wikidata);
    }

}

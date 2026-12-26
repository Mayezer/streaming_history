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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.mayezer.streaminghistory.frontend.*;
import com.mayezer.streaminghistory.history.*;
import com.mayezer.streaminghistory.history.HistoryData.*;
import com.mayezer.streaminghistory.ratings.RatingService;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL}", "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=false", "availability.api-key="})
class FrontendMovieIntegrationTest {
    @Autowired FrontendMovieService frontend;
    @MockitoSpyBean HistoryService history;
    @Autowired RatingService ratings;
    @Autowired JdbcTemplate jdbc;
    @Value("${local.server.port}") int port;
    final JsonMapper json = new JsonMapper();

    @BeforeEach void isolate() {
        reset(history);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE movie CASCADE");
    }
    @AfterEach void cleanup() { reset(history); jdbc.execute("TRUNCATE movie CASCADE"); }

    ViewingForm form(UUID movie, UUID command, Precision precision, LocalDate date, boolean confirm) {
        return new ViewingForm(movie, command, 0L, date, null, null, null, precision, null, Completion.UNKNOWN, confirm);
    }
    void problem(int status, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(HistoryProblem.class, failure -> assertThat(failure.status()).isEqualTo(status));
    }

    @Test void movieCreationReplayIsDurableAndNeverMergesHomonymsOrChangesExistingFields() {
        UUID command = UUID.randomUUID();
        assertThat(history.createMovie(command, "  Homônimo fictício  ", null)).isEqualTo(command);
        assertThat(history.createMovie(command, "Homônimo fictício", null)).isEqualTo(command);
        problem(409, () -> history.createMovie(command, "Outro título", null));
        problem(409, () -> history.createMovie(command, "Homônimo fictício", 2026));
        UUID another = history.createMovie(UUID.randomUUID(), "Homônimo fictício", null);
        assertThat(another).isNotEqualTo(command);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isEqualTo(2);
        assertThat(history.movie(command).title()).isEqualTo("Homônimo fictício");
        assertThat(frontend.movie(command, 0).total()).isZero();
        assertThat(frontend.movie(command, 0).ratingScore()).isNull();
        problem(422, () -> history.createMovie(UUID.randomUUID(), " ", null));
        problem(422, () -> history.createMovie(UUID.randomUUID(), "Teste", 10000));
    }

    @Test void concurrentIdenticalCreationReturnsOneIdentityAndDifferentPayloadConflicts() throws Exception {
        UUID command = UUID.randomUUID();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return history.createMovie(command, "Mesmo cadastro", 2026); });
            var second = executor.submit(() -> { start.await(); return history.createMovie(command, "Mesmo cadastro", 2026); });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(command);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(command);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM movie", Long.class)).isOne();
            problem(409, () -> history.createMovie(command, "Dados diferentes", 2026));
        }
    }

    @Test void viewingFormsKeepExactVersionsEnumsPrecisionsZeroAndAllSessions() {
        UUID movie = history.createMovie("Sessões fictícias", null);
        ratings.save(movie, "0", 0L);
        var date = LocalDate.of(2026,12,1);
        UUID event = history.add(form(movie, UUID.randomUUID(), Precision.DATE, date, false));
        history.add(form(movie, UUID.randomUUID(), Precision.UNKNOWN, null, false));
        history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, date, LocalTime.of(23,30,12), -180,
                "America/Sao_Paulo", Precision.INSTANT, "Plataforma fictícia", Completion.INCOMPLETE, true));
        history.add(new ViewingForm(movie, UUID.randomUUID(), 0L, date, LocalTime.NOON, null,
                "America/Sao_Paulo", Precision.LOCAL_TIME, null, Completion.COMPLETED, true));
        jdbc.update("UPDATE viewing_event SET version = 9007199254740993 WHERE id = ?", event);
        var editor = frontend.existingViewing(event, new FrontendMovie.Csrf("X-CSRF-TOKEN", "fixture"));
        assertThat(editor.form().version()).isEqualTo("9007199254740993");
        assertThat(editor.form().localTime()).isNull(); assertThat(editor.form().utcOffsetMinutes()).isNull();
        assertThat(editor.precisions()).extracting(FrontendMovie.Option::value).containsExactly("DATE", "LOCAL_TIME", "INSTANT", "UNKNOWN");
        var expected = history.viewings(movie,0);
        var actual = frontend.movie(movie,0);
        assertThat(actual.items()).extracting(FrontendMovie.Event::id).containsExactlyElementsOf(expected.items().stream().map(Viewing::id).toList());
        assertThat(actual.total()).isEqualTo(4); assertThat(actual.ratingLabel()).isEqualTo("Deslike"); assertThat(actual.ratingScore()).isEqualTo("0,0");
        assertThat(actual.items().getLast().observedDate()).isNull();
        assertThat(actual.items()).filteredOn(row -> row.occurredAt() != null).singleElement()
                .satisfies(row -> assertThat(row.occurredAt()).isEqualTo(Instant.parse("2026-12-02T02:30:12Z")));
    }

    @Test void paginationMatchesJavaAndReadsNeverWritePersonalData() {
        UUID movie = history.createMovie("Muitas sessões", 2026);
        for (int i=0; i<27; i++) history.add(form(movie, UUID.randomUUID(), Precision.UNKNOWN, null, true));
        var before = jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id");
        for (int page=0; page<3; page++) {
            var actual = frontend.movie(movie,page); var expected = history.viewings(movie,page);
            assertThat(actual.items()).extracting(FrontendMovie.Event::id).containsExactlyElementsOf(expected.items().stream().map(Viewing::id).toList());
            assertThat(actual.number()).isEqualTo(page); assertThat(actual.hasNext()).isEqualTo(expected.hasNext());
        }
        problem(400, () -> frontend.movie(movie,-1));
        assertThat(jdbc.queryForList("SELECT * FROM viewing_event ORDER BY id")).isEqualTo(before);
    }

    @Test void repeatConfirmationReplayEditsAndDeletesKeepRatingsAndOtherSessions() {
        UUID movie = history.createMovie("Repetições fictícias", 2026);
        ratings.save(movie,"0",0L);
        var request = form(movie, UUID.randomUUID(), Precision.UNKNOWN, null, false);
        UUID first = history.add(request);
        assertThat(history.add(request)).isEqualTo(first);
        problem(422, () -> history.add(form(movie,UUID.randomUUID(),Precision.UNKNOWN,null,false)));
        UUID second = history.add(form(movie,UUID.randomUUID(),Precision.UNKNOWN,null,true));
        var edit = new ViewingForm(movie, request.commandId(), 0L, LocalDate.of(2026,12,2), null,null,null,Precision.DATE,"Outra plataforma",Completion.INCOMPLETE,false);
        assertThat(history.edit(first,edit)).isEqualTo(movie);
        problem(409, () -> history.edit(first,edit));
        problem(409, () -> history.delete(first,0L,true));
        problem(422, () -> history.delete(first,1L,false));
        history.delete(first,1L,true);
        problem(409, () -> history.add(request));
        assertThat(history.viewing(second).movieId()).isEqualTo(movie);
        assertThat(frontend.movie(movie,0).total()).isOne();
        assertThat(ratings.rating(movie).scoreTenths()).isZero();
        assertThat(ratings.rating(movie).version()).isOne();
    }

    @Test void deletionSuppressesImportedReceiptsAndEditingKeepsImportedOrigin() {
        UUID movie = history.createMovie("Importado fictício",2026);
        UUID event = history.add(form(movie,UUID.randomUUID(),Precision.UNKNOWN,null,false));
        jdbc.update("UPDATE viewing_event SET origin = 'IMPORTED' WHERE id = ?",event);
        jdbc.update("INSERT INTO import_scope(source,code) VALUES ('NETFLIX','frontend-fixture') ON CONFLICT DO NOTHING");
        UUID receipt = UUID.randomUUID();
        jdbc.update("INSERT INTO source_record(id,source,source_scope,source_fingerprint,viewing_event_id) VALUES (?,'NETFLIX','frontend-fixture',?,?)",receipt,"a".repeat(64),event);
        history.edit(event, form(movie,history.viewing(event).commandId(),Precision.DATE,LocalDate.of(2026,12,1),false));
        assertThat(frontend.movie(movie,0).items().getFirst().originLabel()).isEqualTo("Atividade importada e confirmada");
        history.delete(event,1L,true);
        assertThat(jdbc.queryForObject("SELECT suppressed FROM source_record WHERE id = ?",Boolean.class,receipt)).isTrue();
        assertThat(jdbc.queryForObject("SELECT viewing_event_id FROM source_record WHERE id = ?",UUID.class,receipt)).isNull();
        assertThat(jdbc.queryForObject("SELECT version FROM source_record WHERE id = ?",Long.class,receipt)).isOne();
        jdbc.update("DELETE FROM source_record WHERE id = ?",receipt);
    }

    @Test void detailUsesOneReadOnlySnapshotAcrossConcurrentChanges() throws Exception {
        UUID movie = history.createMovie("Antes",2026); ratings.save(movie,"0",0L);
        var read = new CountDownLatch(1); var resume = new CountDownLatch(1);
        doAnswer(call -> {
            assertThat(jdbc.queryForObject("SHOW transaction_isolation",String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only",String.class)).isEqualTo("on");
            read.countDown(); assertThat(resume.await(10,TimeUnit.SECONDS)).isTrue(); return call.callRealMethod();
        }).when(history).summary(movie);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> frontend.movie(movie,0));
            try {
                assertThat(read.await(10,TimeUnit.SECONDS)).isTrue();
                ratings.save(movie,"10",1L); history.add(form(movie,UUID.randomUUID(),Precision.UNKNOWN,null,false));
            } finally { resume.countDown(); }
            var result = pending.get(10,TimeUnit.SECONDS);
            assertThat(result.total()).isZero(); assertThat(result.items()).isEmpty(); assertThat(result.ratingScore()).isEqualTo("0,0");
            reset(history);
            assertThat(frontend.movie(movie,0).total()).isOne(); assertThat(frontend.movie(movie,0).ratingLabel()).isEqualTo("Amei");
        } finally { resume.countDown(); reset(history); }
    }

    HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build(); }
    HttpResponse<String> get(HttpClient client,String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).build(),HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> post(HttpClient client,String path,String token,String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path))
                .header("Content-Type","application/x-www-form-urlencoded");
        if (token != null) builder.header("X-CSRF-TOKEN",token);
        return client.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }

    @Test void realSessionHttpFormsValidateReplayConflictAndDeleteWithoutLosingRating() throws Exception {
        var client = client(); var response = get(client,"/api/frontend/movies/new");
        var seed = json.readTree(response.body()); var csrf = seed.path("csrf").path("token").asText();
        String body = "commandId="+seed.path("commandId").asText()+"&title=Filme+ficticio&year=2026";
        assertThat(post(client,"/api/frontend/movies",null,body).statusCode()).isEqualTo(403);
        response = post(client,"/api/frontend/movies",csrf,body); assertThat(response.statusCode()).isEqualTo(200);
        UUID movie = UUID.fromString(json.readTree(response.body()).path("movieId").asText());
        assertThat(post(client,"/api/frontend/movies",csrf,body).statusCode()).isEqualTo(200);
        assertThat(post(client,"/api/frontend/movies",csrf,body.replace("Filme+ficticio","Outro")).statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM movie",Long.class)).isOne();
        ratings.save(movie,"0",0L);
        var editor = json.readTree(get(client,"/api/frontend/viewings/new?movieId="+movie).body());
        csrf = editor.path("csrf").path("token").asText();
        body = "movieId="+movie+"&commandId="+editor.path("form").path("commandId").asText()+"&version=0&timePrecision=UNKNOWN&completion=UNKNOWN";
        assertThat(post(client,"/api/frontend/viewings",csrf,body+"&observedDate=2026-12-01").statusCode()).isEqualTo(422);
        assertThat(post(client,"/api/frontend/viewings",csrf,body).statusCode()).isEqualTo(200);
        assertThat(post(client,"/api/frontend/viewings",csrf,body).statusCode()).isEqualTo(200);
        var event = history.viewings(movie,0).items().getFirst();
        String editUrl = "/api/frontend/viewings/"+event.id()+"/edit";
        assertThat(post(client,editUrl,csrf,body+"&platform=Ficticia").statusCode()).isEqualTo(200);
        assertThat(post(client,editUrl,csrf,body).statusCode()).isEqualTo(409);
        String deleteUrl = "/api/frontend/viewings/"+event.id()+"/delete";
        assertThat(post(client,deleteUrl,csrf,"version=1").statusCode()).isEqualTo(422);
        assertThat(post(client,deleteUrl,csrf,"version=0&confirmed=true").statusCode()).isEqualTo(409);
        assertThat(post(client,deleteUrl,csrf,"version=1&confirmed=true").statusCode()).isEqualTo(200);
        assertThat(post(client,"/api/frontend/viewings",csrf,body).statusCode()).isEqualTo(409);
        response=get(client,"/api/frontend/movies/"+movie);
        assertThat(response.statusCode()).isEqualTo(200); assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(response.body()).doesNotContain("commandId","version");
        assertThat(json.readTree(response.body()).path("ratingScore").asText()).isEqualTo("0,0");
        assertThat(frontend.movie(movie,0).total()).isZero();
    }
}

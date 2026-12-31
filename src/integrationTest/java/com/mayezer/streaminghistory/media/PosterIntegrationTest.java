package com.mayezer.streaminghistory.media;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import javax.imageio.ImageIO;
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
        "spring.datasource.password=${TEST_DB_PASSWORD}", "catalog.enabled=true", "availability.api-key=",
        "media.posters.directory=${java.io.tmpdir}/streaming-history-poster-test-${random.uuid}"})
class PosterIntegrationTest {
    static final String ID = "Q9900501", BASE = "/api/frontend/posters/";
    @Autowired PosterService service;
    @Autowired PosterStorage storage;
    @Autowired PosterRepository repository;
    @Autowired CatalogRepository catalog;
    @Autowired DataService data;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean WikidataClient wikidata;
    @MockitoBean CommonsArtworkClient commons;
    @Value("${local.server.port}") int port;
    final JsonMapper json = new JsonMapper();

    @BeforeEach @AfterEach void clean() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isIn("streaming_history_test", "streaming_history_ci");
        jdbc.execute("TRUNCATE film_poster, poster_asset, movie, catalog_metadata CASCADE"); reset(wikidata, commons);
    }
    void seed() throws Exception {
        catalog.save(new Snapshot(new Film(ID,"Imagem fictícia",null,1999,null,null,List.of(),List.of(),1),Instant.now(),Instant.now().plusSeconds(3600)));
        when(wikidata.artwork(ID)).thenReturn(List.of(new WikidataClient.Artwork("Fictional.png", "IMAGE")));
        var bytes = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(60,90,BufferedImage.TYPE_INT_RGB), "png", bytes);
        when(commons.fetch("Fictional.png")).thenReturn(new CommonsArtworkClient.Artwork(bytes.toByteArray(),
                "https://commons.wikimedia.org/wiki/File:Fictional.png", "Fictional author", "CC0", "https://creativecommons.org/publicdomain/zero/1.0/"));
    }
    HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build(); }
    HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).build(),HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> post(HttpClient client, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+BASE+ID+"/refresh"));
        if (token != null) request.header("X-CSRF-TOKEN",token);
        return client.send(request.POST(HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void explicitHttpRefreshPersistsDeduplicatedAssetsWithSafeLocalDelivery() throws Exception {
        seed(); var client = client(); var first = get(client, BASE+ID);
        assertThat(first.statusCode()).isEqualTo(200); verifyNoInteractions(wikidata,commons);
        String token = json.readTree(first.body()).at("/csrf/token").asString();
        assertThat(post(client,null).statusCode()).isEqualTo(403);
        var response = post(client,token); assertThat(response.statusCode()).isEqualTo(200);
        var poster = json.readTree(response.body()).path("poster");
        assertThat(poster.path("state").asString()).isEqualTo("READY");
        String path = poster.path("url").asString(); assertThat(path).matches(BASE+"assets/[a-f0-9]{64}");
        var image = get(client,path); assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).contains("image/jpeg");
        assertThat(image.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(image.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(image.headers().firstValue("Content-Security-Policy").orElse("")).doesNotContain("unsafe-", "wikimedia");
        assertThat(post(client,token).statusCode()).isEqualTo(429);
        jdbc.update("UPDATE film_poster SET attempted_at = now() - interval '2 minutes'");
        assertThat(post(client,token).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM poster_asset",Long.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM viewing_event",Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_rating",Long.class)).isZero();
    }
    @Test void lostObjectFallsBackAndVerifiedRefreshRepairsIt() throws Exception {
        seed(); var view = service.refresh(ID); String checksum = view.url().substring(view.url().lastIndexOf('/')+1);
        byte[] bytes = service.read(checksum); storage.delete(checksum);
        assertThat(service.local(ID).state()).isEqualTo("STORAGE_UNAVAILABLE");
        assertThatThrownBy(() -> service.read(checksum)).isInstanceOf(HistoryProblem.class);
        jdbc.update("UPDATE film_poster SET attempted_at = now() - interval '2 minutes'");
        assertThat(service.refresh(ID).state()).isEqualTo("READY"); assertThat(service.read(checksum)).containsExactly(bytes);
    }
    @Test void backupMetadataRemainsSeparateFromFilteredPersonalJson() throws Exception {
        seed(); service.refresh(ID);
        var export = new String(data.export(),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(export).doesNotContain("poster_asset", "film_poster", "Fictional.png", "creativecommons", "base64");
        assertThatThrownBy(() -> data.restore(export.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(HistoryProblem.class,p -> assertThat(p.status()).isEqualTo(409));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM poster_asset")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void failuresRetainTheLastGoodImageAndExposeTheAttempt() throws Exception {
        seed(); var previous = service.refresh(ID);
        jdbc.update("UPDATE film_poster SET attempted_at = now() - interval '2 minutes'");
        when(wikidata.artwork(ID)).thenThrow(new HistoryProblem(503,"Unavailable"));
        var next = service.refresh(ID); assertThat(next.url()).isEqualTo(previous.url());
        assertThat(next.state()).isEqualTo("UNAVAILABLE"); assertThat(next.fetchedAt()).isEqualTo(previous.fetchedAt());
    }
}

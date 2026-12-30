package com.mayezer.streaminghistory.catalog;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class WikidataBulkClientTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String ENTITY = "http://www.wikidata.org/entity/";
    static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final WikidataBulkClient client = new WikidataBulkClient(builder, Clock.fixed(NOW, ZoneOffset.UTC));
    static final List<WikidataBulkClient.Match> MATCH = List.of(new WikidataBulkClient.Match("Q900001", "movie/123"));

    static Map<String, Object> row(String field, String value, String language) {
        var binding = new LinkedHashMap<String, Object>();
        binding.put("value", value);
        if (language != null) binding.put("xml:lang", language);
        var row = new LinkedHashMap<String, Object>();
        row.put("item", Map.of("value", ENTITY + "Q900001"));
        row.put("field", Map.of("value", field)); row.put("value", binding);
        return row;
    }
    static List<Map<String, Object>> rows() {
        return new ArrayList<>(List.of(row("P4947", "123", null), row("P31", ENTITY + "Q11424", null),
                row("revision", "17", null), row("label", "Título fictício", "pt")));
    }
    static JsonNode response(List<Map<String, Object>> rows) { return JSON.valueToTree(Map.of("results", Map.of("bindings", rows))); }

    @Test void mapsOnlyVerifiedMovieIdentityAndKnownCc0FeaturesWithExistingParser() {
        var rows = rows();
        rows.add(row("P495", ENTITY + "Q155", null));
        rows.add(row("P495", ENTITY + "Q668", null));
        var genre = row("P136", ENTITY + "Q900002", null);
        genre.put("label", Map.of("value", "Ficção fictícia", "xml:lang", "pt")); rows.add(genre);
        rows.add(row("P57", ENTITY + "Q900003", null));
        var date = row("P577", "2026-01-01T00:00:00Z", null); date.put("precision", Map.of("value", "9")); rows.add(date);
        rows.add(row("label", "Título brasileiro", "pt-br"));
        var result = WikidataBulkClient.parse(response(rows), MATCH);
        assertThat(result).singleElement().satisfies(film -> {
            assertThat(film.id()).isEqualTo("Q900001"); assertThat(film.title()).isEqualTo("Título brasileiro");
            assertThat(film.year()).isEqualTo(2026); assertThat(film.revision()).isEqualTo(17);
            assertThat(film.productionCountries()).isEqualTo(new CatalogData.ProductionCountries(List.of("Q155", "Q668"), true));
            assertThat(film.genres()).containsExactly(new CatalogData.Named("Q900002", "Ficção fictícia"));
            assertThat(film.directors()).containsExactly(new CatalogData.Named("Q900003", "Q900003"));
            assertThat(film.runtimeMinutes()).isNull(); assertThat(film.description()).isNull();
        });
        assertThat(JSON.writeValueAsString(result)).doesNotContain("imdb", "rating", "award");
    }

    @Test void missingAmbiguousAndNonMovieEvidenceRemainPending() {
        for (String missing : List.of("label", "revision", "P4947")) {
            var rows = rows(); rows.removeIf(r -> ((Map<?, ?>)r.get("field")).get("value").equals(missing));
            assertThat(WikidataBulkClient.parse(response(rows), MATCH)).isEmpty();
        }
        var conflict = rows(); conflict.add(row("P4947", "456", null));
        assertThat(WikidataBulkClient.parse(response(conflict), MATCH)).isEmpty();
        var notMovie = rows(); notMovie.set(1, row("P31", ENTITY + "Q5", null));
        assertThat(WikidataBulkClient.parse(response(notMovie), MATCH)).isEmpty();
    }

    @Test void encodesSparqlAsDataAndRequestsNoImdbAwardsOrPersonalInputs() {
        server.expect(request -> {
            String query = java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(query).contains("VALUES ?item { wd:Q900001 }", "P4947", "schema:version",
                    "p:P577 ?release", "p:P495 ?origin", "wikibase:DeprecatedRank").doesNotContain("wdt:P577", "wdt:P495");
            assertThat(query).doesNotContain("P345", "P166", "personal", "password", "api_key");
        }).andExpect(header("Accept", "application/sparql-results+json"))
                .andRespond(withSuccess(JSON.writeValueAsString(response(rows())), MediaType.APPLICATION_JSON));
        assertThat(client.verifiedFilms(MATCH)).hasSize(1);
        server.verify();
    }

    @Test void unknownRdfValuesStayUnknownWithoutBlockingVerifiedMovies() {
        for (var binding : List.of(Map.of("type", "bnode", "value", "fictional-node"),
                Map.of("type", "uri", "value", "http://www.wikidata.org/.well-known/genid/fictional-node"))) {
            var rows = rows();
            rows.add(row("P495", ENTITY + "Q155", null));
            for (String field : List.of("P57", "P136", "P495")) {
                var unknown = row(field, "", null); unknown.put("value", binding); rows.add(unknown);
            }
            assertThat(WikidataBulkClient.parse(response(rows), MATCH)).singleElement().satisfies(film -> {
                assertThat(film.productionCountries().complete()).isFalse();
                assertThat(film.directors()).isEmpty(); assertThat(film.genres()).isEmpty();
            });
            var unknownId = row("P4947", "", null); unknownId.put("value", binding); rows.add(unknownId);
            assertThat(WikidataBulkClient.parse(response(rows), MATCH)).isEmpty();
            rows = rows(); rows.remove(1);
            var unknownType = row("P31", "", null); unknownType.put("value", binding); rows.add(unknownType);
            assertThat(WikidataBulkClient.parse(response(rows), MATCH)).isEmpty();
        }
    }

    @Test void validatesIdentityAndBatchLimitsBeforeAnyHttp() {
        for (var invalid : List.of(List.<WikidataBulkClient.Match>of(),
                List.of(new WikidataBulkClient.Match("invalid", "movie/123")),
                List.of(new WikidataBulkClient.Match("Q900001", "tv/123")),
                java.util.stream.IntStream.rangeClosed(1, WikidataBulkClient.MAX_BATCH + 1)
                        .mapToObj(i -> new WikidataBulkClient.Match("Q" + i, "movie/" + i)).toList(),
                java.util.Collections.nCopies(2, MATCH.getFirst()))) {
            assertThatThrownBy(() -> client.verifiedFilms(invalid)).isInstanceOf(HistoryProblem.class);
        }
        server.verify();
    }

    @Test void upstreamPauseIsRespectedWithoutAnotherRequestOrLeakingResponse() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "120").body("private-marker"));
        assertThatThrownBy(() -> client.verifiedFilms(MATCH)).isInstanceOf(HistoryProblem.class).hasMessageNotContaining("private-marker");
        assertThat(client.retryAt()).isEqualTo(NOW.plusSeconds(120));
        assertThatThrownBy(() -> client.verifiedFilms(MATCH)).isInstanceOf(HistoryProblem.class);
        server.verify();
    }

    @Test void rejectsMalformedForeignAndOversizedResponsesRatherThanEmptySuccess() {
        assertThatThrownBy(() -> WikidataBulkClient.parse(JSON.readTree("{}"), MATCH)).isInstanceOf(HistoryProblem.class);
        var foreign = rows(); foreign.getFirst().put("item", Map.of("value", ENTITY + "Q900099"));
        assertThatThrownBy(() -> WikidataBulkClient.parse(response(foreign), MATCH)).isInstanceOf(HistoryProblem.class);
        var unexpected = rows(); unexpected.add(row("awards", "not-used", null));
        assertThatThrownBy(() -> WikidataBulkClient.parse(response(unexpected), MATCH)).isInstanceOf(HistoryProblem.class);
        server.expect(anything()).andRespond(withSuccess(" ".repeat(2_000_001), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.verifiedFilms(MATCH)).isInstanceOf(HistoryProblem.class);
        assertThat(client.retryAt()).isEqualTo(NOW.plusSeconds(60));
        assertThatThrownBy(() -> client.verifiedFilms(MATCH)).isInstanceOf(HistoryProblem.class);
        server.verify();
    }
}

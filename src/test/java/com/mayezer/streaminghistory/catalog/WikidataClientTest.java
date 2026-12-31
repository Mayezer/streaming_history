package com.mayezer.streaminghistory.catalog;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;

class WikidataClientTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Instant NOW = Instant.parse("2026-12-18T18:00:00Z");
    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final WikidataClient client = new WikidataClient(builder, Clock.fixed(NOW, ZoneOffset.UTC));

    static String value(String value) {
        return "{\"rank\":\"normal\",\"mainsnak\":{\"snaktype\":\"value\",\"datavalue\":{\"value\":" + value + "}}}";
    }
    static String entity(String extras) {
        return "{\"id\":\"Q900001\",\"lastrevid\":17,\"labels\":{\"pt\":{\"value\":\"Filme fictício\"}},\"claims\":{\"P31\":["
                + value("{\"id\":\"Q11424\"}") + "]" + extras + "}}";
    }
    static String response(String extras) { return "{\"entities\":{\"Q900001\":" + entity(extras) + "}}"; }

    @Test void wikipediaSitelinksPreserveVerifiedIdentityAndLanguageOrder() {
        var document = JSON.readTree(response(""));
        var links = ((tools.jackson.databind.node.ObjectNode) document.at("/entities/Q900001")).putObject("sitelinks");
        links.putObject("enwiki").put("title", "Film (1999)");
        links.putObject("ptwiki").put("title", "Filme (1999)");
        links.putObject("frwiki").put("title", "Unused");
        server.expect(queryParam("sitefilter", "ptwiki%7Cenwiki")).andRespond(withSuccess(document.toString(), MediaType.APPLICATION_JSON));
        assertThat(client.wikipediaPages("Q900001")).containsExactly(new WikidataClient.WikipediaPage("pt", "Filme (1999)"),
                new WikidataClient.WikipediaPage("en", "Film (1999)")); server.verify();
    }

    @Test void artworkPrefersPostersThenFilmImagesWithoutTitleMatchingOrDeprecatedClaims() {
        server.expect(anything()).andRespond(withSuccess(response(",\"P3383\":[" + value("\"Poster.jpg\"") + "," + value("\"Old.jpg\"").replace("normal", "deprecated")
                + "],\"P18\":[" + value("\"Still.png\"") + "," + value("\"Logo.svg\"") + "]"), MediaType.APPLICATION_JSON));
        assertThat(client.artwork("Q900001")).containsExactly(new WikidataClient.Artwork("Poster.jpg", "POSTER"), new WikidataClient.Artwork("Still.png", "IMAGE"));
        server.verify();
    }

    @Test void productionCountriesIncludeCoproducersAndRejectPartialEvidence() {
        String br = value("{\"id\":\"Q155\"}").replace("normal", "preferred");
        String india = value("{\"id\":\"Q668\"}");
        var film = WikidataClient.film(JSON.readTree(entity(",\"P495\":[" + br + "," + india + "," + br + "]")), JSON.createObjectNode());
        assertThat(film.productionCountries()).isEqualTo(new CatalogData.ProductionCountries(List.of("Q155", "Q668"), true));
        for (String unresolved : List.of("{\"mainsnak\":{\"snaktype\":\"somevalue\"}}", "{}", value("{\"id\":\"invalid\"}"))) {
            var partial = WikidataClient.film(JSON.readTree(entity(",\"P495\":[" + br + "," + unresolved + ","
                    + india.replace("normal", "deprecated") + "]")), JSON.createObjectNode());
            assertThat(partial.productionCountries()).isEqualTo(new CatalogData.ProductionCountries(List.of("Q155"), false));
        }
        assertThat(WikidataClient.film(JSON.readTree(entity("")), JSON.createObjectNode()).productionCountries().complete()).isFalse();
    }

    @Test void availabilityIdentityUsesOnlyOneVerifiedNonDeprecatedImdbClaim() {
        server.expect(request -> assertThat(java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("ids=Q900001", "props=claims", "redirects=no"))
                .andRespond(withSuccess(response(",\"P345\":[" + value("\"tt1234567\"") + ","
                        + value("\"tt7654321\"").replace("normal", "deprecated") + "]"), MediaType.APPLICATION_JSON));
        assertThat(client.imdbId("Q900001")).contains("tt1234567");
        server.verify();
    }

    @ParameterizedTest @ValueSource(strings = {"", ",\"P345\":[{}]", ",\"P345\":[CLAIM1,CLAIM2]"})
    void missingOrAmbiguousImdbIdentityRemainsUnknown(String extras) {
        extras = extras.replace("CLAIM1", value("\"tt1234567\"")).replace("CLAIM2", value("\"tt7654321\""));
        server.expect(anything()).andRespond(withSuccess(response(extras), MediaType.APPLICATION_JSON));
        assertThat(client.imdbId("Q900001")).isEmpty();
    }

    @Test void redirectedIdentityAndNonMovieAreRejectedForAvailability() {
        server.expect(anything()).andRespond(withSuccess(response(",\"P345\":[" + value("\"tt1234567\"") + "]")
                .replace("Q11424", "Q5"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.imdbId("Q900001")).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> client.imdbId("../invalid")).isInstanceOf(HistoryProblem.class);
    }

    @Test void mapsDeclaredTitleYearPrecisionGenresDirectorsAndExactMinutes() {
        String extras = ",\"P1476\":[" + value("{\"text\":\"Original fictício\",\"language\":\"en\"}") + "]"
                + ",\"P577\":[" + value("{\"time\":\"+2026-00-00T00:00:00Z\",\"precision\":9}") + ","
                + value("{\"time\":\"+2020-00-00T00:00:00Z\",\"precision\":8}") + "]"
                + ",\"P2047\":[" + value("{\"amount\":\"+95\",\"unit\":\"http://www.wikidata.org/entity/Q7727\"}") + "]"
                + ",\"P136\":[" + value("{\"id\":\"Q900002\"}") + "]"
                + ",\"P57\":[" + value("{\"id\":\"Q900003\"}") + "]";
        var labels = JSON.readTree("{\"Q900002\":{\"labels\":{\"pt\":{\"value\":\"Gênero fictício\"}}}}");
        var film = WikidataClient.film(JSON.readTree(entity(extras)), labels);
        assertThat(film.title()).isEqualTo("Filme fictício");
        assertThat(film.sourceTitle()).isEqualTo("Original fictício");
        assertThat(film.year()).isEqualTo(2026);
        assertThat(film.runtimeMinutes()).isEqualTo(95);
        assertThat(film.revision()).isEqualTo(17);
        assertThat(film.genres().getFirst().label()).isEqualTo("Gênero fictício");
        assertThat(film.directors().getFirst().label()).isEqualTo("Q900003");
        assertThat(film.description()).isNull();
    }

    @Test void missingUnknownDeprecatedAndOverpreciseDataAreNotInvented() {
        String extras = ",\"P577\":[" + value("{\"time\":\"+1900-00-00T00:00:00Z\",\"precision\":8}") + "]"
                + ",\"P2047\":[" + value("{\"amount\":\"+90.5\",\"unit\":\"http://www.wikidata.org/entity/Q7727\"}") + "]"
                + ",\"P57\":[" + value("{\"id\":\"Q900003\"}").replace("normal", "deprecated") + "]";
        var film = WikidataClient.film(JSON.readTree(entity(extras)), JSON.createObjectNode());
        assertThat(film.year()).isNull();
        assertThat(film.runtimeMinutes()).isNull();
        assertThat(film.sourceTitle()).isNull();
        assertThat(film.directors()).isEmpty();
    }

    @Test void publicationYearDoesNotDependOnTheOrderOrNumberOfReleaseStatements() {
        String recent = value("{\"time\":\"+2026-01-01T00:00:00Z\",\"precision\":11}");
        String earliest = value("{\"time\":\"+2020-01-01T00:00:00Z\",\"precision\":11}");
        String dates = String.join(",", java.util.Collections.nCopies(21, recent)) + "," + earliest;
        var film = WikidataClient.film(JSON.readTree(entity(",\"P577\":[" + dates + "]")), JSON.createObjectNode());
        assertThat(film.year()).isEqualTo(2020);
    }

    @Test void preferredReissueDoesNotHideOriginalReleaseAndPortugueseBrazilLabelWins() {
        String e = entity(",\"P577\":[" + value("{\"time\":\"+1984-01-01T00:00:00Z\",\"precision\":11}") + ","
                + value("{\"time\":\"+1980-01-01T00:00:00Z\",\"precision\":11}").replace("normal", "deprecated") + ","
                + value("{\"time\":\"+2002-01-01T00:00:00Z\",\"precision\":11}").replace("normal", "preferred") + "]")
                .replace("\"labels\":{", "\"labels\":{\"pt-br\":{\"value\":\"Título brasileiro\"},");
        var film = WikidataClient.film(JSON.readTree(e), JSON.createObjectNode());
        assertThat(film.title()).isEqualTo("Título brasileiro");
        assertThat(film.year()).isEqualTo(1984);
    }

    @Test void searchEncodesUserInputUsesPublicReadOnlyContractAndFollowsPagination() {
        server.expect(request -> {
            String query = java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(query).contains("action=query", "sroffset=10", "haswbstatement:P31=Q11424");
            assertThat(query).doesNotContain("api_key", "password", "rating", "maxlag");
        }).andExpect(header("User-Agent", "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)"))
                .andRespond(withSuccess("{\"query\":{\"search\":[{\"title\":\"Q900001\"}]},\"continue\":{\"sroffset\":20}}", MediaType.APPLICATION_JSON));
        server.expect(anything()).andRespond(withSuccess(response(""), MediaType.APPLICATION_JSON));
        var found = client.search("Ficção & ação", 1);
        assertThat(found.hasNext()).isTrue();
        assertThat(found.films()).extracting(CatalogData.Film::id).containsExactly("Q900001");
        server.verify();
    }

    @Test void emptySearchIsAnHonestEmptyResultAndDoesNotRequestEntities() {
        server.expect(anything()).andRespond(withSuccess("{\"query\":{\"search\":[]}}", MediaType.APPLICATION_JSON));
        assertThat(client.search("Nada", 0).films()).isEmpty();
        server.verify();
    }

    @Test void discoveryUsesOnlyThePublicMovieFilterAndDeduplicatesVerifiedIds() {
        server.expect(request -> {
            String query = java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(query).contains("srsearch=haswbstatement:P31=Q11424", "sroffset=80", "srlimit=20");
            assertThat(query).doesNotContain("rating", "history", "maxlag");
        }).andRespond(withSuccess("{\"query\":{\"search\":[{\"title\":\"Q900001\"},{\"title\":\"Q900001\"},{\"title\":\"Q900002\"}]}}", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().toString()).contains("Q900001%7CQ900002"))
                .andRespond(withSuccess(response(""), MediaType.APPLICATION_JSON));
        assertThat(client.discover(4).films()).extracting(CatalogData.Film::id).containsExactly("Q900001");
        server.verify();
    }

    @ParameterizedTest @ValueSource(ints = {-1, 500})
    void discoveryRejectsPagesOutsideTheBoundBeforeHttp(int page) {
        assertThatThrownBy(() -> client.discover(page)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(400));
        server.verify();
    }

    @Test void discoverySkipsMoviesWithoutASupportedTitleInsteadOfDiscardingTheWholePage() {
        server.expect(anything()).andRespond(withSuccess("{\"query\":{\"search\":[{\"title\":\"Q900001\"},{\"title\":\"Q900002\"}]}}", MediaType.APPLICATION_JSON));
        String unlabeled = entity("").replace("Q900001", "Q900002").replace("\"pt\":{\"value\":\"Filme fictício\"}", "\"ja\":{\"value\":\"Filme sem tradução\"}");
        server.expect(anything()).andRespond(withSuccess("{\"entities\":{\"Q900001\":" + entity("") + ",\"Q900002\":" + unlabeled + "}}", MediaType.APPLICATION_JSON));
        assertThat(client.discover(0).films()).extracting(CatalogData.Film::id).containsExactly("Q900001");
        server.verify();
    }

    @Test void discoveryRetrievesTwentyEntitiesInSmallBatchesWithoutRaisingTheBodyLimit() {
        var ids = java.util.stream.IntStream.range(900001, 900021).mapToObj(n -> "Q" + n).toList();
        String rows = ids.stream().map(id -> "{\"title\":\"" + id + "\"}").collect(java.util.stream.Collectors.joining(","));
        server.expect(anything()).andRespond(withSuccess("{\"query\":{\"search\":[" + rows + "]}}", MediaType.APPLICATION_JSON));
        for (int start = 0; start < ids.size(); start += 5) {
            var batch = ids.subList(start, start + 5);
            String entries = batch.stream().map(id -> "\"" + id + "\":" + entity("").replace("Q900001", id))
                    .collect(java.util.stream.Collectors.joining(","));
            server.expect(request -> {
                String query = java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8);
                assertThat(query.split("&")).contains("ids=" + String.join("|", batch));
            }).andRespond(withSuccess("{\"entities\":{" + entries + "}}", MediaType.APPLICATION_JSON));
        }
        assertThat(client.discover(0).films()).extracting(CatalogData.Film::id).containsExactlyElementsOf(ids);
        server.verify();
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{\"query\":{\"search\":[{\"title\":\"bad-id\"}]}}"})
    void discoveryRejectsMalformedResponsesInsteadOfReplacingThePoolWithEmptySuccess(String body) {
        server.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.discover(0)).isInstanceOf(HistoryProblem.class);
        server.verify();
    }

    @Test void rejectsNonMoviesAndMissingEntities() {
        server.expect(anything()).andRespond(withSuccess(response("").replace("Q11424", "Q21191270"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(422));
        server.verify();
    }

    @ParameterizedTest @ValueSource(ints = {401,403,404,500,502})
    void externalHttpErrorsHaveSafeMessages(int status) {
        server.expect(anything()).andRespond(withStatus(HttpStatus.valueOf(status)).body("SECRET-UPSTREAM-DATA"));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class)
                .hasMessageContaining("histórico local").hasMessageNotContaining("SECRET");
        server.verify();
    }

    @ParameterizedTest @ValueSource(strings = {"30", "Fri, 18 Dec 2026 18:01:00 GMT", "inválido"})
    void retryAfterBlocksSubsequentRequestsWithoutImmediateRetries(String retry) {
        server.expect(anything()).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", retry));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> client.detail("Q900001")).hasMessageContaining("pausa");
        server.verify();
    }

    @ParameterizedTest @ValueSource(strings = {"<html>erro</html>", "null", "{}", "{\"error\":{\"code\":\"maxlag\"}}"})
    void malformedOrApiLevelErrorsCannotBecomeEmptySuccess(String body) {
        server.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class);
        server.verify();
    }

    @Test void maxlagReportsTheSafeCauseAndRespectsRetryAfterWithoutAnotherRequest() {
        server.expect(anything()).andRespond(withSuccess(
                "{\"error\":{\"code\":\"maxlag\",\"info\":\"SECRET-UPSTREAM-DATA\"}}", MediaType.APPLICATION_JSON)
                .header("Retry-After", "30"));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class)
                .hasMessageContaining("maxlag").hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> client.detail("Q900001")).hasMessageContaining(NOW.plusSeconds(30).toString());
        server.verify();
    }

    @Test void invalidParametersAreReportedWithoutExposingTheBodyOrImposingARateLimitPause() {
        server.expect(anything()).andRespond(withSuccess(
                "{\"error\":{\"code\":\"badvalue\",\"info\":\"SECRET-UPSTREAM-DATA\"}}", MediaType.APPLICATION_JSON));
        server.expect(anything()).andRespond(withSuccess(response(""), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.detail("Q900001")).hasMessageContaining("badvalue").hasMessageNotContaining("SECRET");
        assertThat(client.detail("Q900001").id()).isEqualTo("Q900001");
        server.verify();
    }

    @Test void unrecognizedUpstreamCodesNeverAppearInTheMessage() {
        server.expect(anything()).andRespond(withSuccess(
                "{\"error\":{\"code\":\"SECRET-CODE\",\"info\":\"SECRET-UPSTREAM-DATA\"}}", MediaType.APPLICATION_JSON)
                .header("Retry-After", "30"));
        assertThatThrownBy(() -> client.detail("Q900001")).hasMessageContaining("erro na API").hasMessageNotContaining("SECRET");
        assertThatThrownBy(() -> client.detail("Q900001")).hasMessageContaining(NOW.plusSeconds(30).toString());
        server.verify();
    }

    @Test void oversizedResponseIsRejected() {
        server.expect(anything()).andRespond(withSuccess(" ".repeat(2_000_001), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class);
    }

    @Test void supportsGzipAndLimitsTheDecodedResponse() throws Exception {
        var output = new java.io.ByteArrayOutputStream();
        try (var gzip = new java.util.zip.GZIPOutputStream(output)) {
            gzip.write(response("").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        server.expect(request -> {
            String query = java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(query).contains("action=wbgetentities", "redirects=no").doesNotContain("maxlag");
        }).andExpect(header("Accept-Encoding", "gzip"))
                .andRespond(withSuccess(output.toByteArray(), MediaType.APPLICATION_JSON).header("Content-Encoding", "gzip"));
        assertThat(client.detail("Q900001").id()).isEqualTo("Q900001");
        server.verify();
    }

    @Test void aDifferentReturnedIdentityCannotSilentlyReplaceTheRequestedId() {
        server.expect(anything()).andRespond(withSuccess(response("").replace("\"id\":\"Q900001\"", "\"id\":\"Q900004\""), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class);
        server.verify();
    }

    @Test void networkFailuresAreSanitized() {
        server.expect(anything()).andRespond(withException(new java.net.SocketTimeoutException("SECRET")));
        assertThatThrownBy(() -> client.detail("Q900001")).isInstanceOf(HistoryProblem.class).hasMessageNotContaining("SECRET");
    }
    @Test void discoveryUsesExactContinuationAndAValidatedGenreScope() {
        server.expect(request -> assertThat(java.net.URLDecoder.decode(request.getURI().getRawQuery(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("haswbstatement:P136=Q157443", "sroffset=120"))
                .andRespond(withSuccess("{\"continue\":{\"sroffset\":141},\"query\":{\"search\":[]}}", MediaType.APPLICATION_JSON));
        assertThat(client.discoverBatch("Q157443", 120).nextOffset()).isEqualTo(141);
        server.verify();
    }
    @ParameterizedTest @ValueSource(strings = {"{}", "{\"sroffset\":0}", "{\"sroffset\":\"20\"}", "{\"sroffset\":10001}"})
    void discoveryRejectsMalformedOrNonAdvancingContinuation(String continuation) {
        server.expect(anything()).andRespond(withSuccess("{\"continue\":" + continuation + ",\"query\":{\"search\":[]}}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.discoverBatch("ALL", 0)).isInstanceOf(HistoryProblem.class);
        server.verify();
    }

}

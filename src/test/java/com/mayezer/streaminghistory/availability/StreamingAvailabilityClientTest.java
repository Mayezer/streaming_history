package com.mayezer.streaminghistory.availability;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.mockito.Mockito.*;

class StreamingAvailabilityClientTest {
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    static final JsonMapper JSON = JsonMapper.builder().build();
    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final Clock clock = mock(Clock.class);
    final StreamingAvailabilityClient client = new StreamingAvailabilityClient(builder, "fixture-secret", clock);
    { when(clock.instant()).thenReturn(NOW); }

    static String offer(String type, String link) {
        return "{\"service\":{\"name\":\"Serviço fictício\"},\"type\":\"" + type + "\",\"addon\":{\"name\":\"Canal separado\"},\"link\":\"" + link + "\"}";
    }
    static String response(String offers) {
        return "{\"showType\":\"movie\",\"imdbId\":\"tt1234567\",\"streamingOptions\":{\"br\":[" + offers + "],\"us\":[" + offer("buy", "https://example.com/us") + "]}}";
    }
    @Test void usesPrivateHeaderExactIdentityAndOnlyBrazilAndPreservesEveryModality() {
        String offers = String.join(",", java.util.List.of("subscription", "rent", "buy", "free", "addon", "ads").stream()
                .map(type -> offer(type, "https://example.com/" + type)).toList());
        server.expect(requestTo("https://api.movieofthenight.com/v4/shows/tt1234567?country=br"))
                .andExpect(header("X-API-Key", "fixture-secret"))
                .andRespond(withSuccess(response(offers), MediaType.APPLICATION_JSON));
        Result result = client.lookup("tt1234567");
        assertThat(result.offers()).extracting(Offer::modality).containsExactly(Modality.values());
        assertThat(result.offers()).extracting(Offer::link).doesNotContain("https://example.com/us");
        assertThat(result.offers().get(4).addon()).isEqualTo("Canal separado");
        server.verify();
    }
    @Test void absentBrazilAndEmptyOffersRemainUnknownAndExpiredOffersAreOmitted() {
        assertThat(StreamingAvailabilityClient.parse(JSON.readTree(response("").replace("\"br\":[],", "")), "tt1234567", NOW).offers()).isEmpty();
        String expired = offer("rent", "https://example.com").replace("\"type\"", "\"expiresOn\":1,\"type\"");
        assertThat(StreamingAvailabilityClient.parse(JSON.readTree(response(expired)), "tt1234567", NOW).offers()).isEmpty();
        server.expect(anything()).andRespond(withResourceNotFound());
        assertThat(client.lookup("tt1234567").offers()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings = {"javascript:alert(1)", "http://example.com/film", "https://user:pass@example.com", "https://127.0.0.1/film", "https://localhost/film", "https://[::1]/film", "//example.com/film", "not a URL"})
    void unsafeLinksAreNotRenderedOrInvented(String link) {
        var result = StreamingAvailabilityClient.parse(JSON.readTree(response(offer("free", link))), "tt1234567", NOW);
        assertThat(result.offers()).hasSize(1);
        assertThat(result.offers().getFirst().link()).isNull();
    }
    @ParameterizedTest @ValueSource(strings = {"null", "{}", "[]", "{\"error\":\"secret\"}", "WRONG_ID", "SERIES", "MISSING_MAP", "INVALID_BR", "UNKNOWN_TYPE"})
    void invalidOrMismatchedResponsesFailInsteadOfReplacingTheCache(String body) {
        body = switch (body) {
            case "WRONG_ID" -> response("").replace("tt1234567", "tt7654321");
            case "SERIES" -> response("").replace("movie", "series");
            case "MISSING_MAP" -> "{\"showType\":\"movie\",\"imdbId\":\"tt1234567\"}";
            case "INVALID_BR" -> response("").replace("\"br\":[]", "\"br\":null");
            case "UNKNOWN_TYPE" -> response(offer("unknown", "https://example.com"));
            default -> body;
        };
        server.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.lookup("tt1234567")).isInstanceOf(HistoryProblem.class)
                .hasMessageNotContaining("fixture-secret").hasMessageNotContaining("\"error\"");
    }
    @Test void retryAfterIsRespectedForOtherMoviesAndAcceptsBothHeaderFormats() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "120"));
        server.expect(anything()).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "Mon, 21 Dec 2026 12:05:00 GMT"));
        assertThatThrownBy(() -> client.lookup("tt1234567")).isInstanceOf(HistoryProblem.class);
        when(clock.instant()).thenReturn(NOW.plusSeconds(119));
        assertThatThrownBy(() -> client.lookup("tt7654321")).hasMessageContaining("em pausa");
        when(clock.instant()).thenReturn(NOW.plusSeconds(120));
        assertThatThrownBy(() -> client.lookup("tt7654321")).isInstanceOf(HistoryProblem.class);
        when(clock.instant()).thenReturn(NOW.plusSeconds(299));
        assertThatThrownBy(() -> client.lookup("tt1234567")).hasMessageContaining("em pausa");
        server.verify();
    }
    @ParameterizedTest @ValueSource(ints = {301, 401, 403, 500})
    void failuresAndRedirectsDoNotExposeCredentialsOrUpstreamBody(int status) {
        server.expect(anything()).andRespond(withStatus(HttpStatus.valueOf(status)).body("fixture-secret upstream").header("Location", "https://example.com"));
        assertThatThrownBy(() -> client.lookup("tt1234567")).isInstanceOf(HistoryProblem.class).hasMessageNotContaining("fixture-secret").hasMessageNotContaining("upstream");
        server.verify();
    }
    @Test void emptyConfigurationAndInvalidIdsMakeNoRequests() {
        var disabled = new StreamingAvailabilityClient(builder, " ", Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(disabled.enabled()).isFalse();
        assertThatThrownBy(() -> disabled.lookup("tt1234567")).hasMessageContaining("não está configurada");
        assertThatThrownBy(() -> client.lookup("../bad")).isInstanceOf(HistoryProblem.class);
        server.verify();
    }
    @Test void boundsResponseSizeAndHandlesTransportFailure() {
        server.expect(anything()).andRespond(withSuccess(" ".repeat(1_000_001), MediaType.APPLICATION_JSON));
        server.expect(anything()).andRespond(withException(new java.io.IOException("fixture-secret")));
        assertThatThrownBy(() -> client.lookup("tt1234567")).isInstanceOf(HistoryProblem.class);
        when(clock.instant()).thenReturn(NOW.plusSeconds(61));
        assertThatThrownBy(() -> client.lookup("tt1234567")).isInstanceOf(HistoryProblem.class).hasMessageNotContaining("fixture-secret");
        server.verify();
    }
}

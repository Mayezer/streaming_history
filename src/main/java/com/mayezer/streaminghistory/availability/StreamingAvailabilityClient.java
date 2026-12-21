package com.mayezer.streaminghistory.availability;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;

@Component
public class StreamingAvailabilityClient {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final RestClient http;
    private final String key;
    private final Clock clock;
    private Instant retryAt = Instant.MIN;

    @Autowired
    public StreamingAvailabilityClient(@Value("${availability.api-key:}") String key) {
        this(builder(), key, Clock.systemUTC());
    }
    StreamingAvailabilityClient(RestClient.Builder builder, String key, Clock clock) {
        this.key = key.strip();
        this.clock = clock;
        http = builder.baseUrl("https://api.movieofthenight.com/v4")
                .defaultHeader("Accept", "application/json")
                .defaultHeader("User-Agent", "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)").build();
    }
    private static RestClient.Builder builder() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory);
    }
    public boolean enabled() { return !key.isEmpty(); }

    public synchronized Result lookup(String imdbId) {
        if (imdbId == null || !imdbId.matches("tt[0-9]{7,12}")) throw new HistoryProblem(400, "Identificador IMDb inválido.");
        if (!enabled()) throw new HistoryProblem(503, "A chave de disponibilidade não está configurada.");
        if (clock.instant().isBefore(retryAt)) throw new HistoryProblem(503, "Fonte de disponibilidade em pausa. Aguarde antes de tentar novamente.");
        retryAt = clock.instant().plusSeconds(1);
        try {
            return http.get().uri(uri -> uri.path("/shows/{id}").queryParam("country", "br").build(imdbId))
                    .header("X-API-Key", key).exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 404) return new Result(imdbId, List.of());
                        if (status != 200) {
                            pause(response.getHeaders().getFirst("Retry-After"));
                            if (status == 401 || status == 403) throw new HistoryProblem(503, "A fonte recusou a chave ou o plano. Confira a configuração local.");
                            throw unavailable();
                        }
                        byte[] body = response.getBody().readNBytes(1_000_001);
                        if (body.length > 1_000_000) throw unavailable();
                        return parse(JSON.readTree(body), imdbId, clock.instant());
                    });
        } catch (RestClientException | tools.jackson.core.JacksonException exception) {
            pause(null);
            throw unavailable();
        } catch (HistoryProblem problem) {
            if (retryAt.isBefore(clock.instant().plusSeconds(60))) pause(null);
            throw problem;
        }
    }

    static Result parse(JsonNode root, String imdbId, Instant now) {
        if (root == null || !root.isObject() || !"movie".equals(root.path("showType").asString(""))
                || !imdbId.equals(root.path("imdbId").asString("")) || !root.path("streamingOptions").isObject()) throw unavailable();
        JsonNode rows = root.path("streamingOptions").path("br");
        if (rows.isMissingNode()) return new Result(imdbId, List.of());
        if (!rows.isArray() || rows.size() > 200) throw unavailable();
        List<Offer> offers = new ArrayList<>();
        for (JsonNode row : rows) {
            String name = text(row.path("service").path("name"), 200);
            Modality modality = switch (row.path("type").asString("")) {
                case "subscription" -> Modality.SUBSCRIPTION;
                case "rent" -> Modality.RENT;
                case "buy" -> Modality.BUY;
                case "free" -> Modality.FREE;
                case "addon" -> Modality.ADDON;
                case "ads" -> Modality.ADS;
                default -> throw unavailable();
            };
            String addon = modality == Modality.ADDON ? text(row.path("addon").path("name"), 200) : null;
            if (name == null || (modality == Modality.ADDON && addon == null)) throw unavailable();
            Instant expiry = null;
            if (row.has("expiresOn")) {
                if (!row.path("expiresOn").isIntegralNumber()) throw unavailable();
                try { expiry = Instant.ofEpochSecond(row.path("expiresOn").asLong()); }
                catch (RuntimeException invalid) { throw unavailable(); }
                if (!expiry.isAfter(now)) continue;
            }
            offers.add(new Offer(name, modality, addon, safeLink(text(row.path("link"), 2048)), expiry));
        }
        return new Result(imdbId, offers.stream().distinct().toList());
    }

    private static String text(JsonNode node, int max) {
        String value = node.isString() ? node.asString().strip() : "";
        return value.isEmpty() || value.length() > max ? null : value;
    }
    private static String safeLink(String value) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getPort() != -1 || uri.getHost().equalsIgnoreCase("localhost") || !uri.getHost().contains(".")
                    || uri.getHost().matches("[0-9.]+") || uri.getHost().contains(":")) return null;
            return uri.toASCIIString();
        } catch (IllegalArgumentException invalid) { return null; }
    }
    private void pause(String header) {
        Instant until = clock.instant().plusSeconds(60);
        if (header != null) {
            try { until = clock.instant().plusSeconds(Math.max(60, Long.parseLong(header))); }
            catch (RuntimeException invalidSeconds) {
                try { until = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
                catch (RuntimeException ignored) { /* Cabeçalho inválido mantém a pausa mínima. */ }
            }
        }
        retryAt = until.isAfter(clock.instant().plusSeconds(60)) ? until : clock.instant().plusSeconds(60);
    }
    private static HistoryProblem unavailable() {
        return new HistoryProblem(503, "Não foi possível consultar a fonte de disponibilidade. Informação atual desconhecida.");
    }
}

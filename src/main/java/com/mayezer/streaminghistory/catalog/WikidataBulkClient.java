package com.mayezer.streaminghistory.catalog;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;

/** Consulta delimitada de dados CC0 no índice RDF; não recebe dados pessoais. */
public final class WikidataBulkClient {
    public static final int MAX_BATCH = 200;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ENTITY = "http://www.wikidata.org/entity/";
    private final RestClient http;
    private final Clock clock;
    private Instant retryAt = Instant.MIN;
    public record Match(String id, String tmdbId) {}

    public WikidataBulkClient() { this(builder(), Clock.systemUTC()); }
    WikidataBulkClient(RestClient.Builder builder, Clock clock) {
        this.clock = clock;
        http = builder.baseUrl("https://query.wikidata.org/sparql")
                .defaultHeader("User-Agent", "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)")
                .defaultHeader("Accept", "application/sparql-results+json").build();
    }
    private static RestClient.Builder builder() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(30));
        return RestClient.builder().requestFactory(factory);
    }
    Instant retryAt() { return retryAt; }

    public synchronized List<Film> verifiedFilms(List<Match> matches) {
        if (matches.isEmpty() || matches.size() > MAX_BATCH || matches.stream().map(Match::id).distinct().count() != matches.size()
                || matches.stream().anyMatch(m -> m.id() == null || !m.id().matches("Q[1-9][0-9]{0,14}")
                    || m.tmdbId() == null || !m.tmdbId().matches("movie/[1-9][0-9]{0,14}"))) {
            throw new HistoryProblem(400, "Lote de identidades externas inválido.");
        }
        if (clock.instant().isBefore(retryAt)) throw unavailable();
        String ids = matches.stream().map(m -> "wd:" + m.id()).collect(java.util.stream.Collectors.joining(" "));
        String query = """
                PREFIX wd: <http://www.wikidata.org/entity/>
                PREFIX wdt: <http://www.wikidata.org/prop/direct/>
                PREFIX p: <http://www.wikidata.org/prop/>
                PREFIX ps: <http://www.wikidata.org/prop/statement/>
                PREFIX psv: <http://www.wikidata.org/prop/statement/value/>
                PREFIX wikibase: <http://wikiba.se/ontology#>
                PREFIX schema: <http://schema.org/>
                PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                SELECT DISTINCT ?item ?field ?value ?label ?precision WHERE {
                  VALUES ?item { %s }
                  { ?item wdt:P4947 ?value. BIND("P4947" AS ?field) }
                  UNION { ?item wdt:P31 ?value. BIND("P31" AS ?field) }
                  UNION { ?item schema:version ?value. BIND("revision" AS ?field) }
                  UNION { ?item rdfs:label ?value. FILTER(LANG(?value) IN ("pt-br","pt","en")) BIND("label" AS ?field) }
                  UNION { ?item wdt:P136 ?value. OPTIONAL { ?value rdfs:label ?label. FILTER(LANG(?label) IN ("pt-br","pt","en")) } BIND("P136" AS ?field) }
                  UNION { ?item wdt:P57 ?value. OPTIONAL { ?value rdfs:label ?label. FILTER(LANG(?label) IN ("pt-br","pt","en")) } BIND("P57" AS ?field) }
                  UNION { ?item p:P495 ?origin.
                          ?origin wikibase:rank ?rank. FILTER(?rank != wikibase:DeprecatedRank)
                          OPTIONAL { ?origin ps:P495 ?value. } BIND("P495" AS ?field) }
                  UNION { ?item p:P577 ?release.
                          ?release wikibase:rank ?rank; psv:P577 ?dateNode.
                          FILTER(?rank != wikibase:DeprecatedRank)
                          ?dateNode wikibase:timeValue ?value; wikibase:timePrecision ?precision. BIND("P577" AS ?field) }
                }
                """.formatted(ids);
        try {
            return http.get().uri(uri -> uri.queryParam("query", "{query}").queryParam("format", "json").build(Map.of("query", query)))
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() != 200) {
                            pause(response.getHeaders().getFirst("Retry-After"));
                            throw new HistoryProblem(503, "Wikidata respondeu HTTP " + response.getStatusCode().value() + "; checkpoint preservado.");
                        }
                        var stream = "gzip".equalsIgnoreCase(response.getHeaders().getFirst("Content-Encoding"))
                                ? new java.util.zip.GZIPInputStream(response.getBody()) : response.getBody();
                        byte[] raw = stream.readNBytes(2_000_001);
                        if (raw.length > 2_000_000) throw new HistoryProblem(503, "Resposta Wikidata excedeu 2 MB; checkpoint preservado.");
                        return parse(JSON.readTree(raw), matches);
                    });
        } catch (HistoryProblem failure) {
            if (!clock.instant().isBefore(retryAt)) pause(null);
            throw failure;
        } catch (RestClientException | tools.jackson.core.JacksonException failure) {
            pause(null);
            throw new HistoryProblem(503, "Consulta Wikidata interrompida (" + failure.getClass().getSimpleName() + "); checkpoint preservado.");
        }
    }

    static List<Film> parse(JsonNode root, List<Match> matches) {
        var rows = root.path("results").path("bindings");
        require(rows.isArray() && rows.size() <= 30_000);
        Map<String, ObjectNode> entities = new LinkedHashMap<>();
        for (var match : matches) entities.put(match.id(), JSON.createObjectNode().put("id", match.id()));
        var labels = JSON.createObjectNode();
        for (var row : rows) {
            String id = id(row.path("item").path("value").asString(""));
            require(entities.containsKey(id));
            var entity = entities.get(id);
            String field = row.path("field").path("value").asString("");
            var value = row.path("value");
            String text = value.path("value").asString("");
            boolean unknown = "bnode".equals(value.path("type").asString(""))
                    || "uri".equals(value.path("type").asString(""))
                        && text.startsWith("http://www.wikidata.org/.well-known/genid/");
            if (unknown && List.of("P31", "P136", "P57", "P4947").contains(field)
                    || field.equals("P495") && (unknown || text.isEmpty())) {
                var claim = JSON.createObjectNode().put("rank", "normal");
                claim.withObject("mainsnak").put("snaktype", "somevalue");
                entity.withObject("claims").withArray(field).add(claim);
                continue;
            }
            if (field.equals("label")) { label(entity.withObject("labels"), value); continue; }
            if (field.equals("revision")) {
                try { long revision = Long.parseLong(text); require(revision > 0); entity.put("lastrevid", revision); }
                catch (NumberFormatException invalid) { throw unavailable(); }
                continue;
            }
            JsonNode claimValue;
            switch (field) {
                case "P31", "P136", "P57", "P495" -> {
                    String target = id(text);
                    claimValue = JSON.createObjectNode().put("id", target);
                    label(labels.withObject(target).withObject("labels"), row.path("label"));
                }
                case "P4947" -> { require(text.matches("[1-9][0-9]{0,14}")); claimValue = JSON.getNodeFactory().stringNode(text); }
                case "P577" -> {
                    int precision;
                    try { precision = Integer.parseInt(row.path("precision").path("value").asString("")); }
                    catch (NumberFormatException invalid) { throw unavailable(); }
                    require(precision >= 0 && precision <= 14);
                    String time = text.matches("[0-9]{4}-.*") ? "+" + text : text;
                    claimValue = JSON.createObjectNode().put("time", time).put("precision", precision);
                }
                default -> throw unavailable();
            }
            var claim = JSON.createObjectNode().put("rank", "normal");
            claim.withObject("mainsnak").put("snaktype", "value").withObject("datavalue").set("value", claimValue);
            entity.withObject("claims").withArray(field).add(claim);
        }
        List<Film> films = new ArrayList<>();
        for (var match : matches) {
            var entity = entities.get(match.id());
            var claims = entity.path("claims");
            var tmdb = new java.util.HashSet<String>();
            boolean movie = false;
            for (var claim : claims.path("P4947")) tmdb.add(claim.path("mainsnak").path("datavalue").path("value").asString(""));
            for (var claim : claims.path("P31")) movie |= "Q11424".equals(claim.path("mainsnak").path("datavalue").path("value").path("id").asString(""));
            if (movie && entity.has("lastrevid") && entity.path("labels").isObject() && !entity.path("labels").isEmpty()
                    && tmdb.equals(java.util.Set.of(match.tmdbId().substring(6)))) films.add(WikidataClient.film(entity, labels));
        }
        return List.copyOf(films);
    }
    private static void label(ObjectNode target, JsonNode binding) {
        String language = binding.path("xml:lang").asString("");
        String value = binding.path("value").asString("");
        if (List.of("pt-br", "pt", "en").contains(language) && !value.isBlank() && value.length() <= 1000)
            target.withObject(language).put("value", value);
    }
    private static String id(String uri) {
        require(uri.startsWith(ENTITY) && uri.substring(ENTITY.length()).matches("Q[1-9][0-9]{0,14}"));
        return uri.substring(ENTITY.length());
    }
    private static void require(boolean valid) { if (!valid) throw unavailable(); }
    private static HistoryProblem unavailable() { return new HistoryProblem(503, "Consulta em lote Wikidata indisponível; checkpoint preservado."); }
    private void pause(String header) {
        Instant until = clock.instant().plusSeconds(60);
        if (header != null) {
            try { until = clock.instant().plusSeconds(Math.max(5, Long.parseLong(header))); }
            catch (RuntimeException invalid) {
                try { until = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
                catch (RuntimeException ignored) { /* Pausa mínima para resposta inválida. */ }
            }
        }
        retryAt = until.isAfter(clock.instant().plusSeconds(5)) ? until : clock.instant().plusSeconds(5);
    }
}

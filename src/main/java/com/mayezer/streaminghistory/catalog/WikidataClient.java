package com.mayezer.streaminghistory.catalog;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;

@Component
public class WikidataClient {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final RestClient http;
    private final Clock clock;
    private Instant retryAt = Instant.MIN;

    public WikidataClient() { this(builder(), Clock.systemUTC()); }
    WikidataClient(RestClient.Builder builder, Clock clock) {
        this.clock = clock;
        this.http = builder.baseUrl("https://www.wikidata.org/w/api.php")
                .defaultHeader("User-Agent", "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)")
                .defaultHeader("Accept", "application/json").defaultHeader("Accept-Encoding", "gzip").build();
    }
    private static RestClient.Builder builder() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory);
    }

    public record Search(List<Film> films, boolean hasNext) {}

    public Search search(String title, int page) {
        // shortcut: somente P31=filme; ampliar subclasses quando houver requisito de cobertura validado.
        String literal = title.replaceAll("[^\\p{L}\\p{N}\\s'-]", " ").strip();
        if (literal.isBlank()) throw new HistoryProblem(400, "Busca: informe letras ou números no título.");
        return searchPage("\"" + literal + "\" haswbstatement:P31=Q11424", page, 10);
    }

    public Search discover(int page) {
        if (page < 0 || page >= 500) throw new HistoryProblem(400, "Página de candidatos inválida.");
        return searchPage("haswbstatement:P31=Q11424", page, 20);
    }

    public record DiscoveryPage(List<String> ids, List<Film> films, Integer nextOffset) {}

    public DiscoveryPage discoverBatch(String scope, int offset) {
        if (scope == null || !(scope.equals("ALL") || scope.matches("Q[1-9][0-9]{0,14}"))
                || offset < 0 || offset >= 10000) throw new HistoryProblem(400, "Escopo ou continuação inválidos.");
        String query = "haswbstatement:P31=Q11424" + (scope.equals("ALL") ? "" : " haswbstatement:P136=" + scope);
        var response = get(Map.of("action", "query", "list", "search", "srsearch", query,
                "srnamespace", "0", "srprop", "", "srlimit", "20", "sroffset", Integer.toString(offset)));
        var rows = response.path("query").path("search");
        if (!rows.isArray() || rows.size() > 20) throw unavailable();
        var ids = new ArrayList<String>();
        for (var row : rows) {
            String id = row.path("title").asString("");
            if (!id.matches("Q[1-9][0-9]{0,14}") || ids.contains(id)) throw unavailable();
            ids.add(id);
        }
        Integer next = null;
        if (response.has("continue")) {
            var value = response.path("continue").path("sroffset");
            if (!value.isIntegralNumber() || value.asLong(-1) <= offset || value.asLong(-1) > 10000) throw unavailable();
            next = value.asInt();
        }
        return new DiscoveryPage(List.copyOf(ids), ids.isEmpty() ? List.of() : films(entities(ids), ids), next);
    }

    public synchronized Instant retryAt() { return retryAt; }

    private Search searchPage(String query, int page, int limit) {
        JsonNode response = get(Map.of("action", "query", "list", "search", "srsearch",
                query, "srnamespace", "0", "srprop", "",
                "srlimit", Integer.toString(limit), "sroffset", Integer.toString(page * limit)));
        JsonNode rows = response.path("query").path("search");
        if (!rows.isArray() || rows.size() > limit) throw unavailable();
        List<String> ids = new ArrayList<>();
        for (JsonNode row : rows) {
            String id = row.path("title").asString("");
            if (!id.matches("Q[1-9][0-9]{0,14}")) throw unavailable();
            ids.add(id);
        }
        ids = ids.stream().distinct().toList();
        return new Search(ids.isEmpty() ? List.of() : films(entities(ids), ids), response.has("continue"));
    }

    public Film detail(String id) {
        JsonNode entity = entities(List.of(id)).path(id);
        if (entity.has("missing")) throw new HistoryProblem(404, "Filme não encontrado no Wikidata.");
        if (!id.equals(entity.path("id").asString(""))) throw unavailable();
        if (!itemIds(entity, "P31").contains("Q11424")) {
            throw new HistoryProblem(422, "A fonte não identifica este item diretamente como filme.");
        }
        return film(entity, labelsFor(List.of(entity)));
    }

    public java.util.Optional<String> imdbId(String id) {
        if (id == null || !id.matches("Q[1-9][0-9]{0,14}")) throw new HistoryProblem(400, "Identificador Wikidata inválido.");
        JsonNode entity = get(Map.of("action", "wbgetentities", "ids", id, "props", "claims", "redirects", "no"))
                .path("entities").path(id);
        if (!id.equals(entity.path("id").asString("")) || !itemIds(entity, "P31").contains("Q11424")) throw unavailable();
        var ids = values(entity, "P345").stream().map(value -> value.asString(""))
                .filter(value -> value.matches("tt[0-9]{7,12}")).distinct().toList();
        return ids.size() == 1 ? java.util.Optional.of(ids.getFirst()) : java.util.Optional.empty();
    }

    public record Artwork(String filename, String kind) {}

    public record WikipediaPage(String language, String title) {}

    public List<WikipediaPage> wikipediaPages(String id) {
        if (id == null || !id.matches("Q[1-9][0-9]{0,14}")) throw new HistoryProblem(400, "Identificador Wikidata inválido.");
        var entity = get(Map.of("action", "wbgetentities", "ids", id, "props", "claims|sitelinks",
                "sitefilter", "ptwiki|enwiki", "redirects", "no")).path("entities").path(id);
        if (!id.equals(entity.path("id").asString("")) || !itemIds(entity, "P31").contains("Q11424")) throw unavailable();
        var pages = new ArrayList<WikipediaPage>();
        for (String language : List.of("pt", "en")) {
            String title = text(entity.path("sitelinks").path(language + "wiki").path("title"), 500);
            if (title != null) pages.add(new WikipediaPage(language, title));
        }
        return List.copyOf(pages);
    }

    public List<Artwork> artwork(String id) {
        if (id == null || !id.matches("Q[1-9][0-9]{0,14}")) throw new HistoryProblem(400, "Identificador Wikidata inválido.");
        JsonNode entity = get(Map.of("action", "wbgetentities", "ids", id, "props", "claims", "redirects", "no"))
                .path("entities").path(id);
        if (!id.equals(entity.path("id").asString("")) || !itemIds(entity, "P31").contains("Q11424")) throw unavailable();
        var result = new ArrayList<Artwork>();
        for (String property : List.of("P3383", "P18")) {
            values(entity, property).stream().map(value -> text(value, 500)).filter(java.util.Objects::nonNull)
                    .filter(name -> name.toLowerCase(java.util.Locale.ROOT).matches(".+\\.(jpg|jpeg|png)"))
                    .distinct().limit(2).forEach(name -> result.add(new Artwork(name, property.equals("P3383") ? "POSTER" : "IMAGE")));
        }
        return List.copyOf(result);
    }

    private JsonNode entities(List<String> ids) {
        var entities = JSON.createObjectNode();
        // Claims de filmes populares são extensos; lotes pequenos preservam o teto de 2 MB por resposta.
        for (int start = 0; start < ids.size(); start += 5) {
            JsonNode batch = get(Map.of("action", "wbgetentities", "ids", String.join("|", ids.subList(start, Math.min(start + 5, ids.size()))),
                    "props", "labels|descriptions|claims|info", "languages", "pt-br|pt|en", "redirects", "no")).path("entities");
            if (!batch.isObject()) throw unavailable();
            batch.properties().forEach(entry -> entities.set(entry.getKey(), entry.getValue()));
        }
        return entities;
    }

    private List<Film> films(JsonNode entities, List<String> ids) {
        List<JsonNode> movies = new ArrayList<>();
        for (String id : ids) {
            JsonNode entity = entities.path(id);
            if (itemIds(entity, "P31").contains("Q11424")) {
                if (!id.equals(entity.path("id").asString(""))) throw unavailable();
                if (localized(entity.path("labels")) != null) movies.add(entity);
            }
        }
        JsonNode labels = labelsFor(movies);
        return movies.stream().map(entity -> film(entity, labels)).toList();
    }

    private JsonNode labelsFor(List<JsonNode> movies) {
        var ids = new LinkedHashSet<String>();
        for (JsonNode movie : movies) {
            ids.addAll(itemIds(movie, "P136"));
            ids.addAll(itemIds(movie, "P57"));
        }
        if (ids.isEmpty()) return JSON.createObjectNode();
        // Lotes pequenos mantêm o teto oficial de 50 entidades por consulta pública.
        var labels = JSON.createObjectNode();
        List<String> list = new ArrayList<>(ids);
        for (int i = 0; i < list.size(); i += 50) {
            JsonNode response = get(Map.of("action", "wbgetentities", "ids",
                    String.join("|", list.subList(i, Math.min(i + 50, list.size()))),
                    "props", "labels", "languages", "pt-br|pt|en")).path("entities");
            if (!response.isObject()) throw unavailable();
            response.properties().forEach(entry -> labels.set(entry.getKey(), entry.getValue()));
        }
        return labels;
    }

    static Film film(JsonNode entity, JsonNode labels) {
        String id = entity.path("id").asString("");
        if (!id.matches("Q[1-9][0-9]{0,14}")) throw unavailable();
        String title = localized(entity.path("labels"));
        if (title == null || title.length() > 1000) throw unavailable();
        var originals = values(entity, "P1476");
        String original = originals.isEmpty() ? null : text(originals.getFirst().path("text"), 1000);
        Integer year = null;
        for (JsonNode date : values(entity, "P577")) {
            String time = date.path("time").asString("");
            if (date.path("precision").asInt(0) >= 9 && time.matches("\\+[0-9]{4}-.*")) {
                int candidate = Integer.parseInt(time.substring(1, 5));
                if (candidate > 0 && (year == null || candidate < year)) year = candidate;
            }
        }
        Integer runtime = null;
        var durations = values(entity, "P2047");
        if (!durations.isEmpty()) {
            JsonNode duration = durations.getFirst();
            try {
                BigDecimal amount = new BigDecimal(duration.path("amount").asString(""));
                String unit = duration.path("unit").asString("");
                if (unit.equals("http://www.wikidata.org/entity/Q7727")) runtime = amount.intValueExact();
                if (runtime != null && runtime <= 0) runtime = null;
            } catch (NumberFormatException | ArithmeticException ignored) { /* Unidade/valor incerto permanece ausente. */ }
        }
        return new Film(id, title, original, year, runtime, localized(entity.path("descriptions")),
                named(entity, "P136", labels), named(entity, "P57", labels), entity.path("lastrevid").asLong(0),
                countries(entity.path("claims").path("P495")));
    }

    // A preferred country must not hide other producers or an unresolved statement.
    private static ProductionCountries countries(JsonNode claims) {
        var ids = new java.util.TreeSet<String>();
        boolean complete = claims.isArray();
        for (var claim : claims) {
            String rank = claim.path("rank").asString("normal");
            if (rank.equals("deprecated")) continue;
            var snak = claim.path("mainsnak");
            String id = snak.path("datavalue").path("value").path("id").asString("");
            if (snak.path("snaktype").asString("").equals("value") && id.matches("Q[1-9][0-9]{0,14}")) ids.add(id);
            else complete = false;
            if (!rank.equals("normal") && !rank.equals("preferred")) complete = false;
        }
        return new ProductionCountries(List.copyOf(ids), complete && !ids.isEmpty());
    }

    private static List<Named> named(JsonNode entity, String property, JsonNode labels) {
        return itemIds(entity, property).stream().map(id -> new Named(id,
                java.util.Objects.requireNonNullElse(localized(labels.path(id).path("labels")), id))).toList();
    }
    private static String localized(JsonNode values) {
        for (String language : List.of("pt-br", "pt", "en")) {
            String value = text(values.path(language).path("value"), 1000);
            if (value != null) return value;
        }
        return null;
    }
    private static String text(JsonNode value, int max) {
        String text = value.isString() ? value.asString().strip() : "";
        return text.isEmpty() || text.length() > max ? null : text;
    }
    private static List<JsonNode> values(JsonNode entity, String property) {
        var claims = entity.path("claims").path(property);
        boolean preferred = false;
        // A preferred re-release must not hide an earlier original release.
        if (!property.equals("P577")) {
            for (JsonNode claim : claims) if (claim.path("rank").asString("").equals("preferred")) preferred = true;
        }
        List<JsonNode> values = new ArrayList<>();
        for (JsonNode claim : claims) {
            String rank = claim.path("rank").asString("normal");
            var snak = claim.path("mainsnak");
            if (!rank.equals("deprecated") && (!preferred || rank.equals("preferred"))
                    && snak.path("snaktype").asString("").equals("value") && snak.path("datavalue").has("value")) {
                values.add(snak.path("datavalue").path("value"));
            }
        }
        return values;
    }
    private static List<String> itemIds(JsonNode entity, String property) {
        return values(entity, property).stream().map(value -> value.path("id").asString(""))
                .filter(id -> id.matches("Q[1-9][0-9]{0,14}")).distinct().toList();
    }

    private synchronized JsonNode get(Map<String, String> params) {
        if (clock.instant().isBefore(retryAt)) throw new HistoryProblem(503,
                "Wikidata pediu uma pausa até " + retryAt + ". Aguarde antes de tentar novamente.");
        try {
            return http.get().uri(builder -> {
                // O usuário aguarda estas consultas; API:Etiquette permite omitir maxlag em tarefas interativas.
                builder.queryParam("format", "json").queryParam("formatversion", "2");
                params.forEach(builder::queryParam);
                return builder.build();
            }).exchange((request, response) -> {
                int status = response.getStatusCode().value();
                if (status == 429 || status == 503) {
                    pause(response.getHeaders().getFirst("Retry-After"));
                    throw new HistoryProblem(503, "Wikidata temporariamente indisponível. Aguarde antes de tentar novamente.");
                }
                if (status != 200) throw unavailable();
                var stream = "gzip".equalsIgnoreCase(response.getHeaders().getFirst("Content-Encoding"))
                        ? new java.util.zip.GZIPInputStream(response.getBody()) : response.getBody();
                byte[] body = stream.readNBytes(2_000_001);
                if (body.length > 2_000_000) throw unavailable();
                JsonNode result = JSON.readTree(body);
                if (result == null || !result.isObject()) throw unavailable();
                if (result.has("error")) {
                    String code = result.path("error").path("code").asString("");
                    if (code.equals("maxlag") || code.equals("ratelimited") || response.getHeaders().getFirst("Retry-After") != null) {
                        pause(response.getHeaders().getFirst("Retry-After"));
                    }
                    String reason = switch (code) {
                        case "maxlag" -> "servidores temporariamente atrasados (maxlag); aguarde antes de tentar novamente";
                        case "ratelimited" -> "limite de consultas atingido (ratelimited); aguarde antes de tentar novamente";
                        case "badvalue", "unknown_action", "missingparam", "badinteger", "toomanyvalues" ->
                                "parâmetros da consulta recusados (" + code + ")";
                        default -> "erro na API";
                    };
                    throw new HistoryProblem(503, "Wikidata: " + reason + ". O histórico local continua disponível.");
                }
                return result;
            });
        } catch (RestClientException | tools.jackson.core.JacksonException ex) { throw unavailable(); }
    }
    private void pause(String header) {
        Instant until = clock.instant().plusSeconds(5);
        if (header != null) {
            try { until = clock.instant().plusSeconds(Math.max(5, Long.parseLong(header))); }
            catch (RuntimeException invalidSeconds) {
                try { until = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
                catch (RuntimeException ignored) { /* Pausa mínima para cabeçalho inválido. */ }
            }
        }
        retryAt = until.isAfter(clock.instant().plusSeconds(5)) ? until : clock.instant().plusSeconds(5);
    }
    private static HistoryProblem unavailable() {
        return new HistoryProblem(503, "Não foi possível consultar o Wikidata. O histórico local continua disponível.");
    }
}

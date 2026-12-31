package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.mayezer.streaminghistory.catalog.WikidataClient.WikipediaPage;

@Component
public class WikipediaSynopsisClient {
    public static final String LICENSE = "CC BY-SA 4.0", LICENSE_URL = "https://creativecommons.org/licenses/by-sa/4.0/";
    public record Synopsis(String text, String language, String title, long revision) {}
    static class Unlicensed extends IOException {}
    private final RestClient http;
    private final Clock clock;
    private Instant retryAt = Instant.MIN;

    public WikipediaSynopsisClient() { this(builder(), Clock.systemUTC()); }
    WikipediaSynopsisClient(RestClient.Builder builder, Clock clock) {
        this.clock = clock;
        http = builder.defaultHeader("User-Agent", "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)")
                .defaultHeader("Accept", "application/json").build();
    }
    private static RestClient.Builder builder() {
        var factory = new SimpleClientHttpRequestFactory() {
            @Override protected void prepareConnection(java.net.HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method); connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(Duration.ofSeconds(2)); factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory);
    }

    synchronized Optional<Synopsis> fetch(String id, WikipediaPage article) throws IOException {
        if (!id.matches("Q[1-9][0-9]{0,14}") || !List.of("pt", "en").contains(article.language())
                || article.title() == null || article.title().isBlank() || article.title().length() > 500)
            throw new IOException("Invalid synopsis identity");
        String endpoint = "https://" + article.language() + ".wikipedia.org/w/api.php";
        var query = uri(endpoint).queryParam("action", "query").queryParam("titles", article.title())
                .queryParam("redirects", "1").queryParam("prop", "pageprops|revisions")
                .queryParam("ppprop", "wikibase_item|disambiguation").queryParam("rvprop", "ids")
                .queryParam("meta", "siteinfo").queryParam("siprop", "rightsinfo");
        var response = get(query.build().encode().toUri());
        String license = response.path("query").path("rightsinfo").path("url").asString("");
        if (!LICENSE_URL.equals(license) && !(LICENSE_URL + "deed." + article.language()).equals(license)) throw new Unlicensed();
        var page = response.path("query").path("pages").path(0);
        if (page.path("ns").asInt(-1) != 0 || page.path("pageprops").has("disambiguation")
                || !id.equals(page.path("pageprops").path("wikibase_item").asString(""))) return Optional.empty();
        long revision = page.path("revisions").path(0).path("revid").asLong(0);
        String title = page.path("title").asString("");
        if (revision <= 0 || title.isBlank() || title.length() > 500) throw new IOException("Invalid article revision");
        var parsed = get(uri(endpoint).queryParam("action", "parse").queryParam("oldid", revision)
                .queryParam("prop", "text|revid").queryParam("disableeditsection", "1").build().encode().toUri()).path("parse");
        if (parsed.path("revid").asLong(0) != revision || !title.equals(parsed.path("title").asString(""))
                || parsed.path("pageid").asLong(-1) != page.path("pageid").asLong(0))
            throw new IOException("Article revision mismatch");
        String text = plot(parsed.path("text").asString(""), article.language());
        return text.isBlank() ? Optional.empty() : Optional.of(new Synopsis(text, article.language(), title, revision));
    }

    private static UriComponentsBuilder uri(String endpoint) {
        return UriComponentsBuilder.fromUriString(endpoint).queryParam("format", "json").queryParam("formatversion", "2");
    }

    private JsonNode get(URI uri) throws IOException {
        if (retryAt.isAfter(clock.instant())) throw new IOException("Synopsis provider backoff active");
        try {
            return http.get().uri(uri).exchange((request, response) -> {
                int status = response.getStatusCode().value();
                if (status == 429 || status == 503 || response.getHeaders().getFirst("Retry-After") != null) {
                    Instant next = clock.instant().plusSeconds(60);
                    String header = response.getHeaders().getFirst("Retry-After");
                    if (header != null) {
                        try { next = clock.instant().plusSeconds(Math.max(60, Long.parseLong(header))); }
                        catch (RuntimeException invalid) {
                            try { next = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
                            catch (RuntimeException ignored) { /* Keep the minimum pause. */ }
                        }
                    }
                    retryAt = next.isAfter(clock.instant().plusSeconds(60)) ? next : clock.instant().plusSeconds(60);
                    throw new IOException("Synopsis provider requested a pause");
                }
                if (status != 200) throw new IOException("Synopsis provider unavailable");
                byte[] bytes = response.getBody().readNBytes(2_000_001);
                if (bytes.length > 2_000_000) throw new IOException("Synopsis response too large");
                var json = new JsonMapper().readTree(bytes);
                if (json == null || !json.isObject()) throw new IOException("Invalid synopsis response");
                if (json.has("error")) {
                    if (List.of("maxlag", "ratelimited").contains(json.path("error").path("code").asString("")))
                        retryAt = clock.instant().plusSeconds(60);
                    throw new IOException("Synopsis API error");
                }
                return json;
            });
        } catch (org.springframework.web.client.RestClientException | tools.jackson.core.JacksonException failure) {
            throw new IOException("Synopsis request failed", failure);
        }
    }

    static String plot(String html, String language) throws IOException {
        var headings = language.equals("pt") ? List.of("enredo", "sinopse", "argumento") : List.of("plot", "synopsis", "plot summary");
        var text = new StringBuilder();
        new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
            final StringBuilder heading = new StringBuilder();
            int headingLevel, plotLevel, excluded;
            boolean paragraph, readingHeading, finished;
            @Override public void handleStartTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
                if (List.of(HTML.Tag.TABLE, HTML.Tag.SUP, HTML.Tag.SCRIPT, HTML.Tag.STYLE, HTML.Tag.BLOCKQUOTE).contains(tag)) excluded++;
                if (excluded > 0) return;
                String name = tag.toString();
                if (name.matches("h[1-6]")) {
                    headingLevel = name.charAt(1) - '0'; heading.setLength(0); readingHeading = true;
                    if (plotLevel > 0 && headingLevel <= plotLevel) finished = true;
                }
                if (tag == HTML.Tag.P) paragraph = true;
            }
            @Override public void handleEndTag(HTML.Tag tag, int position) {
                if (List.of(HTML.Tag.TABLE, HTML.Tag.SUP, HTML.Tag.SCRIPT, HTML.Tag.STYLE, HTML.Tag.BLOCKQUOTE).contains(tag)) {
                    excluded = Math.max(0, excluded - 1); return;
                }
                if (excluded > 0) return;
                if (readingHeading && tag.toString().matches("h[1-6]")) {
                    readingHeading = false;
                    if (!finished && headings.contains(heading.toString().strip().toLowerCase(Locale.ROOT))) plotLevel = headingLevel;
                }
                if (tag == HTML.Tag.P) {
                    if (paragraph && plotLevel > 0 && !finished && !text.isEmpty()) text.append("\n\n");
                    paragraph = false;
                }
            }
            @Override public void handleText(char[] data, int position) {
                if (excluded > 0) return;
                if (readingHeading) heading.append(data);
                else if (paragraph && plotLevel > 0 && !finished) text.append(data);
            }
        }, true);
        String result = text.toString().replace('\u00a0', ' ').replaceAll("[^\\S\\n]+", " ")
                .replaceAll(" *\\n *", "\n").strip();
        if (result.length() > 20000) throw new IOException("Plot section too long");
        return result;
    }
}

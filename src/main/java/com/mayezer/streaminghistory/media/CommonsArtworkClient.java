package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.net.URI;
import java.time.*;
import java.time.format.DateTimeFormatter;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class CommonsArtworkClient {
    record Artwork(byte[] bytes, String sourceUrl, String author, String license, String licenseUrl) {}
    static class Unlicensed extends IOException {}
    private final RestClient http;
    private final Clock clock;
    private Instant retryAt = Instant.MIN;

    public CommonsArtworkClient() { this(builder(), Clock.systemUTC()); }
    CommonsArtworkClient(RestClient.Builder builder, Clock clock) {
        this.clock = clock;
        http = builder.defaultHeader("User-Agent", "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)").build();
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

    synchronized Artwork fetch(String filename) throws IOException {
        URI query = org.springframework.web.util.UriComponentsBuilder.fromUriString("https://commons.wikimedia.org/w/api.php")
                .queryParam("action", "query").queryParam("format", "json").queryParam("formatversion", "2")
                .queryParam("prop", "imageinfo").queryParam("iiprop", "url|mime|extmetadata")
                .queryParam("iiurlwidth", "640").queryParam("titles", "File:" + filename).build().encode().toUri();
        JsonNode metadata = JsonMapper.builder().build().readTree(get(query, 1_048_576));
        JsonNode info = metadata.path("query").path("pages").path(0).path("imageinfo").path(0);
        var extra = info.path("extmetadata");
        String licenseUrl = extra.path("LicenseUrl").path("value").asString("");
        boolean publicDomain = "pd".equals(extra.path("License").path("value").asString(""))
                && "false".equalsIgnoreCase(extra.path("Copyrighted").path("value").asString(""))
                && "Public domain".equals(extra.path("LicenseShortName").path("value").asString(""));
        if (licenseUrl.startsWith("//")) licenseUrl = "https:" + licenseUrl;
        licenseUrl = licenseUrl.replace("http://", "https://");
        if (!publicDomain && !licenseUrl.matches("https://creativecommons\\.org/(licenses/by(-sa)?/(2\\.0|2\\.5|3\\.0|4\\.0)|publicdomain/(zero|mark)/1\\.0)/?"))
            throw new Unlicensed();
        if (!extra.path("Restrictions").path("value").asString("").isBlank()) throw new Unlicensed();
        String author = plain(extra.path("Artist").path("value").asString(""));
        String license = plain(extra.path("LicenseShortName").path("value").asString(""));
        String source = info.path("descriptionurl").asString("");
        if (author.isBlank() || author.length() > 2000 || license.isBlank() || license.length() > 100
                || !allowed(source, "commons.wikimedia.org", "/wiki/File:")) throw new Unlicensed();
        if (publicDomain) licenseUrl = source;
        String mime = info.path("mime").asString("");
        if (!mime.equals("image/jpeg") && !mime.equals("image/png")) throw new IOException("Unsupported media");
        String url = info.path("thumburl").asString(info.path("url").asString(""));
        // Wikimedia appends analytics parameters; they are unnecessary for local copies.
        url = url.split("\\?", 2)[0];
        if (!allowed(url, "upload.wikimedia.org", "/wikipedia/commons/")
                && !allowed(url, "thumb.wikimedia.org", "/wikipedia/commons/")) throw new IOException("Unexpected image origin");
        return new Artwork(get(URI.create(url), LocalPosterStorage.MAX_BYTES), source, author, license, licenseUrl);
    }

    static boolean allowed(String url, String host, String path) {
        try {
            URI uri = URI.create(url);
            return "https".equals(uri.getScheme()) && host.equals(uri.getHost()) && uri.getPort() == -1
                    && uri.getUserInfo() == null && uri.getFragment() == null && uri.getQuery() == null
                    && uri.getPath().startsWith(path);
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private byte[] get(URI uri, int limit) throws IOException {
        if (retryAt.isAfter(clock.instant())) throw new IOException("Provider backoff active");
        try {
            return http.get().uri(uri).exchange((request, response) -> {
                int status = response.getStatusCode().value();
                if (status == 429 || status == 503) {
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
                }
                if (status != 200) throw new IOException("Media provider unavailable");
                byte[] bytes = response.getBody().readNBytes(limit + 1);
                if (bytes.length > limit) throw new IOException("Media response too large");
                return bytes;
            });
        } catch (org.springframework.web.client.RestClientException failure) { throw new IOException("Media request failed", failure); }
    }

    private static String plain(String html) {
        return HtmlUtils.htmlUnescape(html.replaceAll("<[^>]*>", " ")).replaceAll("\\s+", " ").strip();
    }
}

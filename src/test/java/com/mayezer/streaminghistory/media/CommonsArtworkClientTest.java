package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.hamcrest.Matchers.containsString;

class CommonsArtworkClientTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final CommonsArtworkClient client = new CommonsArtworkClient(builder, Clock.fixed(Instant.parse("2026-12-31T00:00:00Z"), ZoneOffset.UTC));
    static final String URL = "https://upload.wikimedia.org/wikipedia/commons/a/ab/Fictional.jpg";
    static String metadata(String license, String image) {
        return """
                {"query":{"pages":[{"imageinfo":[{"url":"%s","mime":"image/jpeg",
                "descriptionurl":"https://commons.wikimedia.org/wiki/File:Fictional.jpg",
                "extmetadata":{"LicenseUrl":{"value":"%s"},"LicenseShortName":{"value":"CC BY 4.0"},
                "Artist":{"value":"<a href='https://example.org'>Fictional &amp; author</a>"}}}]}]}}
                """.formatted(image, license);
    }
    @Test void requiresMachineReadablePermissionAndRetainsPlainAttribution() throws Exception {
        server.expect(requestTo(containsString("https://commons.wikimedia.org/w/api.php?")))
                .andRespond(withSuccess(metadata("https://creativecommons.org/licenses/by/4.0/", URL), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess(new byte[]{1,2,3}, MediaType.IMAGE_JPEG));
        var result = client.fetch("Fictional.jpg");
        assertThat(result.author()).isEqualTo("Fictional & author"); assertThat(result.bytes()).hasSize(3); server.verify();
    }
    @Test void unknownPermissionNeverDownloadsBytes() {
        server.expect(anything()).andRespond(withSuccess(metadata("https://example.org/fair-use", URL), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.fetch("Fictional.jpg")).isInstanceOf(CommonsArtworkClient.Unlicensed.class); server.verify();
    }
    @Test void rejectsUnexpectedImageOriginBeforeDownload() {
        server.expect(anything()).andRespond(withSuccess(metadata("https://creativecommons.org/licenses/by/4.0/", "http://127.0.0.1/private"), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.fetch("Fictional.jpg")).isInstanceOf(IOException.class); server.verify();
    }
    @Test void honorsRetryAfterWithoutSleepingOrRetrying() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "3600"));
        assertThatThrownBy(() -> client.fetch("Fictional.jpg")).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> client.fetch("Fictional.jpg")).isInstanceOf(IOException.class).hasMessageContaining("backoff"); server.verify();
    }
    @Test void rejectsRedirects() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.FOUND).header("Location", "http://127.0.0.1/"));
        assertThatThrownBy(() -> client.fetch("Fictional.jpg")).isInstanceOf(Exception.class); server.verify();
    }
    @Test void acceptsExplicitPublicDomainAndTheCurrentThumbnailOriginWithoutTrackingParameters() throws Exception {
        String response = metadata("", "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/ab/Fictional.jpg?utm_source=commons.wikimedia.org")
                .replace("\"LicenseUrl\":", "\"License\":{\"value\":\"pd\"},\"Copyrighted\":{\"value\":\"False\"},\"LicenseUrl\":")
                .replace("CC BY 4.0", "Public domain");
        server.expect(anything()).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/ab/Fictional.jpg"))
                .andRespond(withSuccess(new byte[]{1}, MediaType.IMAGE_JPEG));
        var result = client.fetch("Fictional.jpg");
        assertThat(result.licenseUrl()).isEqualTo("https://commons.wikimedia.org/wiki/File:Fictional.jpg"); server.verify();
    }
    @Test void refusesOversizedMetadataWithoutFetchingAnImage() {
        server.expect(anything()).andRespond(withSuccess("x".repeat(1_048_577), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.fetch("Fictional.jpg")).isInstanceOf(Exception.class); server.verify();
    }
    @Test void originValidationRequiresHttpsExactHostAndNoCredentials() {
        for (String url : new String[]{"https://upload.wikimedia.org.evil.org/wikipedia/commons/x", "https://user@upload.wikimedia.org/wikipedia/commons/x",
                "https://upload.wikimedia.org:8443/wikipedia/commons/x", "file:///etc/passwd", "https://upload.wikimedia.org/wikipedia/commons/x?q=x"})
            assertThat(CommonsArtworkClient.allowed(url,"upload.wikimedia.org","/wikipedia/commons/")).isFalse();
    }
}

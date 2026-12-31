package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import com.mayezer.streaminghistory.catalog.WikidataClient.WikipediaPage;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.hamcrest.Matchers.containsString;

class WikipediaSynopsisClientTest {
    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final WikipediaSynopsisClient client = new WikipediaSynopsisClient(builder, Clock.fixed(Instant.parse("2026-12-31T00:00:00Z"), ZoneOffset.UTC));
    static final String ID = "Q9900701";
    static final WikipediaPage PT = new WikipediaPage("pt", "Filme (1999)");
    String metadata(String id, String license) {
        return """
                {"query":{"rightsinfo":{"url":"%s"},"pages":[{"pageid":42,"ns":0,"title":"Filme (1999)",
                "pageprops":{"wikibase_item":"%s"},"revisions":[{"revid":123}]}]}}
                """.formatted(license, id);
    }
    void identity(String id, String license) {
        server.expect(requestTo(containsString("https://pt.wikipedia.org/w/api.php?")))
                .andExpect(queryParam("titles", "Filme%20(1999)")).andExpect(queryParam("prop", "pageprops%7Crevisions"))
                .andRespond(withSuccess(metadata(id, license), MediaType.APPLICATION_JSON));
    }
    void parsed(String html, long revision) {
        var json = new JsonMapper().createObjectNode();
        json.putObject("parse").put("title", PT.title()).put("pageid", 42).put("revid", revision).put("text", html);
        server.expect(queryParam("oldid", "123")).andRespond(withSuccess(json.toString(), MediaType.APPLICATION_JSON));
    }
    @Test void selectsOnlyPlotAtVerifiedRevisionAndRetainsPlainText() throws Exception {
        identity(ID, WikipediaSynopsisClient.LICENSE_URL);
        parsed("<p>Descrição curta.</p><h2>Sinopse</h2><p>Uma <i>viagem</i> &amp; um encontro.<sup>[1]</sup></p><h3>Desfecho</h3><p>O retorno.</p><h2>Elenco</h2><p>Não é sinopse.</p>", 123);
        var result = client.fetch(ID, PT).orElseThrow();
        assertThat(result.text()).isEqualTo("Uma viagem & um encontro.\n\nO retorno.");
        assertThat(result.language()).isEqualTo("pt"); assertThat(result.revision()).isEqualTo(123); server.verify();
    }
    @Test void titleMatchCannotOverrideAnotherWikidataIdentity() throws Exception {
        identity("Q9900702", WikipediaSynopsisClient.LICENSE_URL);
        assertThat(client.fetch(ID, PT)).isEmpty(); server.verify();
    }
    @Test void acceptsTheOfficialLocalizedLicenseDeed() throws Exception {
        identity(ID, WikipediaSynopsisClient.LICENSE_URL + "deed.pt");
        parsed("<h2>Sinopse</h2><p>Texto permitido.</p>", 123);
        assertThat(client.fetch(ID, PT).orElseThrow().text()).isEqualTo("Texto permitido."); server.verify();
    }
    @Test void unknownRightsNeverDownloadPlotText() {
        identity(ID, "https://example.org/unknown");
        assertThatThrownBy(() -> client.fetch(ID, PT)).isInstanceOf(WikipediaSynopsisClient.Unlicensed.class); server.verify();
    }
    @Test void shortDescriptionNeverBecomesSynopsis() throws Exception {
        identity(ID, WikipediaSynopsisClient.LICENSE_URL); parsed("<p>Um filme de 1999.</p><h2>Elenco</h2><p>Outra informação.</p>", 123);
        assertThat(client.fetch(ID, PT)).isEmpty(); server.verify();
    }
    @Test void mismatchedRevisionIsRejected() {
        identity(ID, WikipediaSynopsisClient.LICENSE_URL); parsed("<h2>Sinopse</h2><p>Texto.</p>", 124);
        assertThatThrownBy(() -> client.fetch(ID, PT)).isInstanceOf(IOException.class).hasMessageContaining("mismatch"); server.verify();
    }
    @Test void stripsUntrustedMarkupReferencesTablesAndQuotedImports() throws Exception {
        String html = "<h2>Enredo</h2><p>A &lt;img src=x&gt; &quot;história&quot;.</p><table><tr><td><p>Omitido.</p></td></tr></table><blockquote><p>Citação externa.</p></blockquote><script>alert(1)</script><p>Fim.</p>";
        assertThat(WikipediaSynopsisClient.plot(html, "pt")).isEqualTo("A <img src=x> \"história\".\n\nFim.");
    }
    @Test void recognizesPortugueseAndEnglishPlotHeadingsWithoutMixingLanguages() throws Exception {
        for (String heading : new String[]{"Enredo", "Sinopse", "Argumento"})
            assertThat(WikipediaSynopsisClient.plot("<h2>"+heading+"</h2><p>Texto.</p>", "pt")).isEqualTo("Texto.");
        assertThat(WikipediaSynopsisClient.plot("<h2>Plot</h2><p>Text.</p>", "en")).isEqualTo("Text.");
        assertThat(WikipediaSynopsisClient.plot("<h2>Plot</h2><p>Text.</p>", "pt")).isEmpty();
    }
    @Test void rejectsExcessiveResponseAndTextInsteadOfTruncatingSilently() {
        server.expect(anything()).andRespond(withSuccess("x".repeat(2_000_001), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.fetch(ID, PT)).isInstanceOf(IOException.class); server.verify();
        assertThatThrownBy(() -> WikipediaSynopsisClient.plot("<h2>Sinopse</h2><p>"+"x".repeat(20001)+"</p>", "pt"))
                .isInstanceOf(IOException.class).hasMessageContaining("long");
    }
    @Test void honorsRetryAfterAndNeverFollowsRedirects() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "3600"));
        assertThatThrownBy(() -> client.fetch(ID, PT)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> client.fetch(ID, PT)).isInstanceOf(IOException.class).hasMessageContaining("backoff"); server.verify();
    }
    @Test void redirectsAndMalformedJsonFailClosed() {
        server.expect(anything()).andRespond(withStatus(HttpStatus.FOUND).header("Location", "http://127.0.0.1/private"));
        assertThatThrownBy(() -> client.fetch(ID, PT)).isInstanceOf(IOException.class); server.verify();
    }
}

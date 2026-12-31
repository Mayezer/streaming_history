package com.mayezer.streaminghistory.media;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import static org.assertj.core.api.Assertions.*;

@Tag("liveSynopsis")
class SynopsisLiveTest {
    @Test void retrievesAPublicPlotThroughVerifiedIdentityAndLicensedArticleRevision() throws Exception {
        var pages = new WikidataClient().wikipediaPages("Q151599");
        assertThat(pages).isNotEmpty();
        var source = new WikipediaSynopsisClient().fetch("Q151599", pages.getFirst()).orElseThrow();
        assertThat(source.language()).isEqualTo("pt"); assertThat(source.text().length()).isBetween(100, 20000);
        assertThat(source.revision()).isPositive(); assertThat(source.title()).isNotBlank();
    }
}

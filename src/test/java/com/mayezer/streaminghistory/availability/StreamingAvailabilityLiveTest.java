package com.mayezer.streaminghistory.availability;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import static org.assertj.core.api.Assertions.*;

@Tag("liveAvailability")
class StreamingAvailabilityLiveTest {
    @Test void verifiesPublicMovieIdentityAndRealBrazilianOffersWithoutPersonalData() {
        assertThat(new WikidataClient().imdbId("Q47703")).contains("tt0068646");
        var result = new StreamingAvailabilityClient(System.getenv("STREAMING_AVAILABILITY_API_KEY")).lookup("tt0068646");
        assertThat(result.imdbId()).isEqualTo("tt0068646");
        assertThat(result.offers()).as("A fonte deve confirmar ao menos uma oferta BR neste teste de integração real").isNotEmpty();
        assertThat(result.offers()).allSatisfy(offer -> {
            assertThat(offer.service()).isNotBlank();
            assertThat(offer.modality()).isNotNull();
        });
    }
}

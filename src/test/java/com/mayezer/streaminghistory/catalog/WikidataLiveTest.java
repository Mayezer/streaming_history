package com.mayezer.streaminghistory.catalog;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

@Tag("liveCatalog")
class WikidataLiveTest {
    @Test void readsAPublicMovieAndSearchWithoutCredentialsOrPersonalData() {
        var client = new WikidataClient();
        var film = client.detail("Q151599");
        assertThat(film.id()).isEqualTo("Q151599");
        assertThat(film.title()).isNotBlank();
        assertThat(film.year()).isEqualTo(1927);
        assertThat(film.directors()).isNotEmpty();
        assertThat(client.search("Metropolis", 0).films()).isNotEmpty();
    }
}

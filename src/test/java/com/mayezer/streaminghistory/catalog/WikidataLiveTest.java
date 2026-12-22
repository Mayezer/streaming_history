package com.mayezer.streaminghistory.catalog;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

@Tag("liveCatalog")
class WikidataLiveTest {
    @Test void bulkVerifiesAPublicTmdbIdentityWithBackgroundPolicy() {
        var films = new WikidataBulkClient().verifiedFilms(
                java.util.List.of(new WikidataBulkClient.Match("Q47703", "movie/238")));
        assertThat(films).singleElement().satisfies(film -> {
            assertThat(film.id()).isEqualTo("Q47703");
            assertThat(film.title()).isNotBlank();
            assertThat(film.year()).isEqualTo(1972);
        });
    }

    @Test void resolvesPublicImdbIdentityForAvailability() {
        assertThat(new WikidataClient().imdbId("Q47703")).contains("tt0068646");
    }

    @Test void discoversVerifiedMoviesWithoutUsingAnyPersonalInput() {
        var films = new WikidataClient().discover(0).films();
        assertThat(films).isNotEmpty().hasSizeLessThanOrEqualTo(20);
        assertThat(films).extracting(com.mayezer.streaminghistory.catalog.CatalogData.Film::id).doesNotHaveDuplicates();
        assertThat(films).allSatisfy(film -> {
            assertThat(film.id()).matches("Q[1-9][0-9]{0,14}");
            assertThat(film.title()).isNotBlank();
        });
    }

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

package com.mayezer.streaminghistory.media;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class PosterServiceTest {
    final CatalogService catalog = mock(CatalogService.class);
    final WikidataClient wikidata = mock(WikidataClient.class);
    final CommonsArtworkClient commons = mock(CommonsArtworkClient.class);
    final PosterRepository repository = mock(PosterRepository.class);
    final PosterStorage storage = mock(PosterStorage.class);
    final PosterService service = new PosterService(catalog, wikidata, commons, repository, storage, true);
    final String id = "Q9900501", checksum = "a".repeat(64);
    PosterServiceTest() {
        when(catalog.enabled()).thenReturn(true);
        when(catalog.cachedDetail(id)).thenReturn(Optional.of(mock(CatalogData.Snapshot.class)));
        when(repository.find(id)).thenReturn(Optional.empty());
    }
    PosterRepository.Entry entry(String state) {
        return new PosterRepository.Entry(checksum, "Fictional.jpg", "https://commons.wikimedia.org/wiki/File:Fictional.jpg",
                "Fictional author", "CC0", "https://creativecommons.org/publicdomain/zero/1.0/", "IMAGE",
                Instant.now().minusSeconds(3600), Instant.now().minusSeconds(3600), state);
    }
    @Test void ordinaryReadsNeverContactSourcesAndUnlinkedWorksStayUnknown() {
        assertThat(service.local(id).state()).isEqualTo("UNKNOWN");
        assertThat(service.local(UUID.randomUUID().toString()).state()).isEqualTo("UNLINKED");
        verifyNoInteractions(wikidata, commons, storage);
    }
    @Test void missingImageDoesNotCreateAnAsset() {
        when(wikidata.artwork(id)).thenReturn(List.of());
        service.refresh(id); verify(repository).state(eq(id), eq("MISSING"), any());
        verifyNoInteractions(commons, storage);
    }
    @Test void unlicensedPosterFallsBackToAnAssociatedFilmImage() throws Exception {
        when(wikidata.artwork(id)).thenReturn(List.of(new WikidataClient.Artwork("Poster.jpg", "POSTER"), new WikidataClient.Artwork("Still.png", "IMAGE")));
        when(commons.fetch("Poster.jpg")).thenThrow(new CommonsArtworkClient.Unlicensed());
        var source = new CommonsArtworkClient.Artwork(PosterStorageTest.png(30,40), "https://commons.wikimedia.org/wiki/File:Still.png",
                "Author", "CC0", "https://creativecommons.org/publicdomain/zero/1.0/");
        when(commons.fetch("Still.png")).thenReturn(source);
        service.refresh(id);
        verify(storage).put(matches("[a-f0-9]{64}"), any());
        verify(repository).save(eq(id), anyString(), any(), eq("Still.png"), eq(source), eq("IMAGE"));
    }
    @Test void providerFailurePreservesThePreviousAssociation() {
        when(repository.find(id)).thenReturn(Optional.of(entry("READY")));
        when(wikidata.artwork(id)).thenThrow(new HistoryProblem(503, "Unavailable"));
        assertThat(service.refresh(id).url()).endsWith(checksum);
        verify(repository).state(eq(id), eq("UNAVAILABLE"), any()); verifyNoInteractions(commons);
    }
    @Test void storageFailureIsVisibleAndNeverExposesAnUnreferencedAsset() throws Exception {
        when(repository.find(id)).thenReturn(Optional.of(entry("READY")));
        doThrow(new IOException("Unavailable")).when(storage).read(checksum);
        assertThat(service.local(id).state()).isEqualTo("STORAGE_UNAVAILABLE");
        assertThatThrownBy(() -> service.read(checksum)).isInstanceOf(HistoryProblem.class);
        verify(storage, times(1)).read(checksum);
    }
    @Test void refreshRequiresEnabledSourcesAndThrottlesRepeatedActions() {
        when(catalog.enabled()).thenReturn(false);
        assertThatThrownBy(() -> service.refresh(id)).isInstanceOf(HistoryProblem.class); verifyNoInteractions(wikidata, commons);
        when(catalog.enabled()).thenReturn(true);
        var prior = entry("READY");
        when(repository.find(id)).thenReturn(Optional.of(new PosterRepository.Entry(prior.checksum(), prior.sourceFile(), prior.sourceUrl(),
                prior.author(), prior.license(), prior.licenseUrl(), prior.kind(), prior.fetchedAt(), Instant.now(), "READY")));
        assertThatThrownBy(() -> service.refresh(id)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(429));
    }
}

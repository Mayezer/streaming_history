package com.mayezer.streaminghistory.media;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.CatalogData;
import com.mayezer.streaminghistory.catalog.CatalogService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TrailerServiceTest {
    final CatalogService catalog = mock(CatalogService.class);
    final TrailerRepository repository = mock(TrailerRepository.class);
    final TrailerService service = new TrailerService(catalog, repository);
    final UUID movie = UUID.randomUUID();
    @Test void localIdentityAndSourceIdentityReadTheSameReviewedLink() {
        when(catalog.cachedDetail("Q9900801")).thenReturn(Optional.of(mock(CatalogData.Snapshot.class)));
        when(catalog.localId("Q9900801")).thenReturn(Optional.of(movie));
        when(repository.rated(movie)).thenReturn(Optional.of(true));
        when(repository.find(movie)).thenReturn(Optional.of(new TrailerRepository.Link("abcdefghijk", "Trailer", "Publisher", "en", "TRAILER", null, Instant.now())));
        assertThat(service.local("Q9900801")).isEqualTo(service.local(movie.toString()));
        verify(catalog, never()).detail(anyString(), anyBoolean());
    }
    @Test void unratedAndUnlinkedFilmsNeverExposeAStoredLink() {
        when(repository.rated(movie)).thenReturn(Optional.of(false));
        assertThat(service.local(movie.toString()).state()).isEqualTo("UNRATED");
        verify(repository, never()).find(any());
        when(catalog.cachedDetail("Q9900801")).thenReturn(Optional.of(mock(CatalogData.Snapshot.class)));
        assertThat(service.local("Q9900801").state()).isEqualTo("UNLINKED");
    }
    @Test void distinguishesMissingLinksAndInvalidOrUnknownIdentities() {
        when(repository.rated(movie)).thenReturn(Optional.of(true));
        assertThat(service.local(movie.toString()).state()).isEqualTo("MISSING");
        assertThatThrownBy(() -> service.local("bad")).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(400));
        assertThatThrownBy(() -> service.local(UUID.randomUUID().toString())).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(404));
        assertThatThrownBy(() -> service.local("Q9900802")).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(404));
    }
}

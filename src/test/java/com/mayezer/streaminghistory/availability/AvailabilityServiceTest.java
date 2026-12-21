package com.mayezer.streaminghistory.availability;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.*;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.availability.AvailabilityData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AvailabilityServiceTest {
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    final AvailabilityRepository repository = mock(AvailabilityRepository.class);
    final CatalogRepository catalog = mock(CatalogRepository.class);
    final WikidataClient wikidata = mock(WikidataClient.class);
    final StreamingAvailabilityClient client = mock(StreamingAvailabilityClient.class);
    final Clock clock = mock(Clock.class);
    final AvailabilityService service = new AvailabilityService(repository, catalog, wikidata, client, true, clock);
    Entry entry;

    @BeforeEach void setup() {
        when(clock.instant()).thenReturn(NOW);
        when(client.enabled()).thenReturn(true);
        when(catalog.snapshot("Q900001")).thenReturn(Optional.of(new CatalogData.Snapshot(
                new CatalogData.Film("Q900001", "Fictício", null, null, null, null, List.of(), List.of(), 1), NOW, NOW.plusSeconds(86400))));
        when(repository.cached(anyList())).thenAnswer(call -> entry == null ? Map.of() : Map.of("Q900001", entry));
        doAnswer(call -> {
            Entry next = call.getArgument(1);
            entry = next.result() == null && entry != null ? new Entry(entry.result(), entry.fetchedAt(), entry.expiresAt(), next.attemptedAt(), next.errorCode()) : next;
            return null;
        }).when(repository).save(anyString(), any());
    }
    @Test void localReadsAndFreshCacheNeverCallEitherExternalSource() {
        entry = new Entry(new Result("tt1234567", List.of()), NOW.minusSeconds(5), NOW.plusSeconds(86400), NOW.minusSeconds(5), null);
        assertThat(service.local("Q900001").cache()).isEqualTo(entry);
        assertThat(service.lookup("Q900001").cache()).isEqualTo(entry);
        service.cached(List.of("Q900001"));
        verifyNoInteractions(wikidata);
        verify(client, never()).lookup(anyString());
        verify(repository, never()).save(any(), any());
    }
    @Test void identityIsVerifiedAndExpiryIsBoundedByBothTtlAndOfferExpiry() {
        Instant expiry = NOW.plusSeconds(3600);
        when(wikidata.imdbId("Q900001")).thenReturn(Optional.of("tt1234567"));
        when(client.lookup("tt1234567")).thenReturn(new Result("tt1234567", List.of(new Offer("Fictício", Modality.RENT, null, null, expiry))));
        assertThat(service.lookup("Q900001").cache().expiresAt()).isEqualTo(expiry);
        assertThat(entry.result().imdbId()).isEqualTo("tt1234567");
        assertThat(entry.fetchedAt()).isEqualTo(NOW);
        verify(wikidata).imdbId("Q900001");
        verify(client).lookup("tt1234567");
    }
    @Test void absentIdentityDoesNotQueryAvailabilityAndIsCachedForADay() {
        when(wikidata.imdbId("Q900001")).thenReturn(Optional.empty());
        assertThat(service.lookup("Q900001").cache().result().imdbId()).isNull();
        assertThat(entry.expiresAt()).isEqualTo(NOW.plusSeconds(86400));
        service.lookup("Q900001");
        verify(wikidata).imdbId("Q900001");
        verify(client, never()).lookup(anyString());
    }

    @Test void offerThatExpiresDuringTheRequestIsNotCachedAsCurrentForAnotherDay() {
        when(wikidata.imdbId("Q900001")).thenReturn(Optional.of("tt1234567"));
        when(client.lookup("tt1234567")).thenReturn(new Result("tt1234567", List.of(new Offer("Fictício", Modality.FREE, null, null, NOW))));
        assertThat(service.lookup("Q900001").cache().result().offers()).isEmpty();
        assertThat(entry.expiresAt()).isEqualTo(NOW.plusSeconds(86400));
    }
    @Test void failurePreservesOldOffersAndMarksThemStaleEvenWhenTheyWereRecentlyFetched() {
        var old = new Result("tt1234567", List.of(new Offer("Fictício", Modality.BUY, null, null, null)));
        entry = new Entry(old, NOW.minusSeconds(90000), NOW.minusSeconds(3600), NOW.minusSeconds(90000), null);
        when(wikidata.imdbId("Q900001")).thenThrow(new HistoryProblem(503, "Fonte em pausa."));
        var result = service.lookup("Q900001");
        assertThat(result.stale()).isTrue();
        assertThat(result.warning()).isEqualTo("Fonte em pausa.");
        assertThat(result.cache().result()).isEqualTo(old);
        assertThat(result.cache().fetchedAt()).isEqualTo(NOW.minusSeconds(90000));
        assertThat(result.cache().errorCode()).isEqualTo("SOURCE_UNAVAILABLE");
        assertThat(service.lookup("Q900001").warning()).contains("Aguarde um minuto");
        verify(wikidata).imdbId("Q900001");
    }
    @Test void failureWithoutAnySnapshotRemainsUnknownAndCanRecoverAfterCooldown() {
        when(wikidata.imdbId("Q900001")).thenThrow(new HistoryProblem(503, "Indisponível."))
                .thenReturn(Optional.of("tt1234567"));
        when(client.lookup("tt1234567")).thenReturn(new Result("tt1234567", List.of()));
        assertThat(service.lookup("Q900001").cache().result()).isNull();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        var recovered = service.lookup("Q900001");
        assertThat(recovered.warning()).isNull();
        assertThat(recovered.cache().errorCode()).isNull();
        assertThat(recovered.cache().result().offers()).isEmpty();
    }
    @Test void missingConfigurationAndDisabledCatalogLeaveCacheAndPersonalDataAlone() {
        when(client.enabled()).thenReturn(false);
        assertThat(service.lookup("Q900001").warning()).contains("sem chave");
        when(client.enabled()).thenReturn(true);
        var disabled = new AvailabilityService(repository, catalog, wikidata, client, false, clock);
        assertThat(disabled.lookup("Q900001").enabled()).isFalse();
        verifyNoInteractions(wikidata);
        verify(client, never()).lookup(any());
        verify(repository, never()).save(any(), any());
    }
    @Test void invalidAndUnknownFilmsAreRejectedBeforeAnyExternalRequest() {
        assertThatThrownBy(() -> service.lookup("../bad")).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> service.lookup("Q900002")).isInstanceOf(HistoryProblem.class);
        verifyNoInteractions(wikidata, client, repository);
    }
}

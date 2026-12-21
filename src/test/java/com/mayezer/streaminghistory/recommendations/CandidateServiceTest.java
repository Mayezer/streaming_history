package com.mayezer.streaminghistory.recommendations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CandidateServiceTest {
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    final CandidateRepository repository = mock(CandidateRepository.class);
    final WikidataClient client = mock(WikidataClient.class);
    final CandidateService service = new CandidateService(repository, client, true, Clock.fixed(NOW, ZoneOffset.UTC));

    static Film film(int n) { return new Film("Q" + n, "Fictício " + n, null, null, null, null, List.of(), List.of(), 1); }

    @Test void discoveryIsBoundedToFivePagesAndOneHundredMovies() {
        for (int page = 0; page < 5; page++) {
            int first = 900000 + page * 20;
            when(client.discover(page)).thenReturn(new WikidataClient.Search(
                    IntStream.range(first, first + 20).mapToObj(CandidateServiceTest::film).toList(), true));
        }
        service.refresh();
        @SuppressWarnings("unchecked") ArgumentCaptor<List<Film>> films = ArgumentCaptor.forClass(List.class);
        verify(repository).replace(films.capture(), eq(NOW));
        assertThat(films.getValue()).hasSize(100).extracting(Film::id).doesNotHaveDuplicates();
        verify(client, never()).discover(5);
        assertThat(service.running()).isFalse();
    }

    @Test void duplicatedIdentitiesAcrossPagesAreStoredOnlyOnce() {
        when(client.discover(0)).thenReturn(new WikidataClient.Search(List.of(film(900001)), true));
        when(client.discover(1)).thenReturn(new WikidataClient.Search(List.of(film(900001), film(900002)), false));
        service.refresh();
        verify(repository).replace(List.of(film(900001), film(900002)), NOW);
        verify(client, never()).discover(2);
    }

    @Test void emptySuccessIsRecordedAndDoesNotPretendThatOldMoviesWereReturned() {
        when(client.discover(0)).thenReturn(new WikidataClient.Search(List.of(), false));
        service.refresh();
        verify(repository).replace(List.of(), NOW);
        verify(repository, never()).failed(any());
    }

    @Test void partialRemoteFailurePreservesTheWholePreviousPoolAndCache() {
        when(client.discover(0)).thenReturn(new WikidataClient.Search(List.of(film(900001)), true));
        when(client.discover(1)).thenThrow(new HistoryProblem(503, "SECRET-UPSTREAM"));
        service.refresh();
        verify(repository).failed(NOW);
        verify(repository, never()).replace(anyList(), any());
        assertThat(service.running()).isFalse();
    }

    @Test void disabledSourceKeepsLocalReadsAvailableWithoutHttp() {
        var disabled = new CandidateService(repository, client, false);
        var pool = new Pool(List.of(), 0, 0, null, NOW);
        when(repository.pool()).thenReturn(pool);
        assertThat(disabled.pool()).isSameAs(pool);
        assertThatThrownBy(disabled::refresh).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(503));
        verifyNoInteractions(client);
    }

    @Test void cooldownAppliesToFailedAttemptsAndSurvivesServiceRecreation() {
        when(repository.refresh()).thenReturn(Optional.of(new Refresh(NOW.minusSeconds(59), null, "SOURCE_UNAVAILABLE")));
        assertThatThrownBy(service::refresh).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(429));
        verifyNoInteractions(client);
        assertThat(service.running()).isFalse();
    }

    @Test void concurrentRefreshIsRejectedWhileLocalReadRemainsAvailable() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(client.discover(0)).thenAnswer(call -> {
            started.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Sem liberação");
            return new WikidataClient.Search(List.of(film(900001)), false);
        });
        var pool = new Pool(List.of(), 0, 0, null, NOW);
        when(repository.pool()).thenReturn(pool);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var future = executor.submit(service::refresh);
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(service.running()).isTrue();
                assertThat(service.pool()).isSameAs(pool);
                assertThatThrownBy(service::refresh).isInstanceOfSatisfying(HistoryProblem.class,
                        e -> assertThat(e.status()).isEqualTo(409));
            } finally { release.countDown(); }
            future.get(10, TimeUnit.SECONDS);
        }
        verify(client, times(1)).discover(0);
        assertThat(service.running()).isFalse();
    }
}

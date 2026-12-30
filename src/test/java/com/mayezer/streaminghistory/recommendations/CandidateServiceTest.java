package com.mayezer.streaminghistory.recommendations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import com.mayezer.streaminghistory.catalog.WikidataClient;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CandidateServiceTest {
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    final CandidateRepository repository = mock(CandidateRepository.class);
    final WikidataClient client = mock(WikidataClient.class);
    final ModelService models = mock(ModelService.class);
    final GenrePreferenceService preferences = mock(GenrePreferenceService.class);
    { when(preferences.profile()).thenReturn(GenreProfile.EMPTY); }
    final CandidateService service = new CandidateService(repository, client, true, models, Clock.fixed(NOW, ZoneOffset.UTC), preferences);

    static Film film(int n) { return new Film("Q" + n, "Fictício " + n, null, 1985, null, null, List.of(), List.of(), 1, new ProductionCountries(List.of("Q155"), true)); }

    @Test void comparisonReadsOnePoolAndOneProfileWithoutRefreshingTrainingOrWriting() {
        var pool = RecommendationComparisonTest.pool(12);
        List<Evidence> evidence = List.of(new Evidence(UUID.randomUUID(), film(900001), 100, List.of()));
        when(repository.pool()).thenReturn(pool);
        when(repository.evidence()).thenReturn(evidence);
        when(models.rank(pool, evidence)).thenReturn(RecommendationComparisonTest.trained(pool, null));
        var result = service.comparison();
        assertThat(result.pool()).isSameAs(pool);
        assertThat(result.strategies()).hasSize(3);
        verify(repository).pool();
        verify(repository).evidence();
        verify(models).rank(pool, evidence);
        verifyNoMoreInteractions(repository, models);
        verifyNoInteractions(client);
    }

    @Test void interestSavesTheServerScoreAndRejectsChangedStrategiesAndIneligibleMovies() {
        var pool = new Pool(List.of(new Candidate(new com.mayezer.streaminghistory.catalog.CatalogData.Snapshot(
                film(900001), NOW, NOW.plusSeconds(86400)), null, 0)), 1, 0, null, NOW);
        when(repository.pool()).thenReturn(pool);
        when(repository.evidence()).thenReturn(List.of());
        when(models.rank(pool, List.of())).thenReturn(new Ranking(pool,
                List.of(new Suggestion(pool.items().getFirst(), 9.25, List.of())), Mode.PERSONALIZED, "content-v1"));
        service.markInterest("Q900001", "content-v1");
        verify(repository).saveInterest("Q900001", "content-v1", 9.25);
        assertThatThrownBy(() -> service.markInterest("Q900001", "ridge-v1-0000000000000000"))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> service.markInterest("Q900002", "content-v1"))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(404));
        verifyNoInteractions(client);
    }

    @Test void interestRejectsInvalidInputsAndUndoUsesTheExactRegistrationId() {
        for (String id : new String[]{null, "Q0", "<script>"}) {
            assertThatThrownBy(() -> service.markInterest(id, "content-v1")).isInstanceOf(HistoryProblem.class);
        }
        for (String strategy : new String[]{null, "<script>", "ridge-v1-INVALID"}) {
            assertThatThrownBy(() -> service.markInterest("Q900001", strategy)).isInstanceOf(HistoryProblem.class);
        }
        verifyNoInteractions(repository);
        UUID id = UUID.randomUUID();
        when(repository.deleteInterest("Q900001", "content-v1", id)).thenReturn(1, 0);
        service.undoInterest("Q900001", "content-v1", id);
        assertThatThrownBy(() -> service.undoInterest("Q900001", "content-v1", id))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> service.undoInterest("Q900001", "content-v1", null)).isInstanceOf(HistoryProblem.class);
    }

    @Test void feedbackRejectsInvalidIdentifiersVersionsAndPagesBeforeWriting() {
        for (String id : new String[]{null, "Q0", "Q-1", "Q1234567890123456", "<script>"}) {
            assertThatThrownBy(() -> service.dismiss(id, 0L)).isInstanceOfSatisfying(HistoryProblem.class,
                    e -> assertThat(e.status()).isEqualTo(400));
        }
        for (Long version : new Long[]{null, -1L}) {
            assertThatThrownBy(() -> service.dismiss("Q900001", version)).isInstanceOfSatisfying(HistoryProblem.class,
                    e -> assertThat(e.status()).isEqualTo(422));
            assertThatThrownBy(() -> service.undoFeedback(UUID.randomUUID(), version)).isInstanceOfSatisfying(HistoryProblem.class,
                    e -> assertThat(e.status()).isEqualTo(422));
        }
        for (int page : new int[]{-1, 1_000_001}) {
            assertThatThrownBy(() -> service.feedback(page)).isInstanceOfSatisfying(HistoryProblem.class,
                    e -> assertThat(e.status()).isEqualTo(400));
        }
        verifyNoInteractions(repository, client);
    }

    @Test void feedbackRemainsAvailableWithTheRemoteSourceDisabled() {
        UUID id = UUID.randomUUID();
        var disabled = new CandidateService(repository, client, false, models, preferences);
        when(repository.feedbackMovie("Q900001")).thenReturn(id);
        when(repository.lockFeedback(id)).thenReturn(new Feedback(id, null, null, 3, null));
        disabled.dismiss("Q900001", 3L);
        verify(repository).saveFeedback(id, 4);
        when(repository.lockFeedback(id)).thenReturn(new Feedback(id, null, null, 4, NOW));
        disabled.undoFeedback(id, 4L);
        verify(repository).deleteFeedback(id);
        verifyNoInteractions(client);
    }

    @Test void feedbackRejectsStaleVersionsRepeatedDismissalsAndUndoWithoutFeedback() {
        UUID id = UUID.randomUUID();
        when(repository.feedbackMovie("Q900001")).thenReturn(id);
        for (Feedback current : List.of(new Feedback(id, null, null, 2, null), new Feedback(id, null, null, 1, NOW))) {
            when(repository.lockFeedback(id)).thenReturn(current);
            assertThatThrownBy(() -> service.dismiss("Q900001", 1L)).isInstanceOfSatisfying(HistoryProblem.class,
                    e -> assertThat(e.status()).isEqualTo(409));
        }
        when(repository.lockFeedback(id)).thenReturn(new Feedback(id, null, null, 2, null));
        assertThatThrownBy(() -> service.undoFeedback(id, 2L)).isInstanceOfSatisfying(HistoryProblem.class,
                e -> assertThat(e.status()).isEqualTo(409));
        verify(repository, never()).saveFeedback(any(), anyLong());
        verify(repository, never()).deleteFeedback(any());
        verifyNoInteractions(client);
    }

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
        var disabled = new CandidateService(repository, client, false, models, preferences);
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

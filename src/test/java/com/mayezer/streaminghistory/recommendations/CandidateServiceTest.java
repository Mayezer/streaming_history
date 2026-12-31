package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import com.mayezer.streaminghistory.catalog.CatalogIngestionService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CandidateServiceTest {
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    final CandidateRepository repository = mock(CandidateRepository.class);
    final CatalogIngestionService client = mock(CatalogIngestionService.class);
    final ModelService models = mock(ModelService.class);
    final GenrePreferenceService preferences = mock(GenrePreferenceService.class);
    { when(preferences.profile()).thenReturn(GenreProfile.EMPTY); }
    final CandidateService service = new CandidateService(repository, client, true, models, preferences);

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

    @Test void refreshDelegatesToResumableIngestion() {
        service.refresh();
        verify(client).refresh("ALL", false);
        service.refresh("Q157443", true);
        verify(client).refresh("Q157443", true);
    }
}

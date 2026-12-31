package com.mayezer.streaminghistory.catalog;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.GenrePreferenceService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogIngestionServiceTest {
    static final Instant NOW = Instant.parse("2026-12-31T12:00:00Z");
    final CatalogIngestionRepository repository = mock(CatalogIngestionRepository.class);
    final WikidataClient client = mock(WikidataClient.class);
    final GenrePreferenceService preferences = mock(GenrePreferenceService.class);
    final CatalogIngestionService service = new CatalogIngestionService(repository, client, preferences, true, Clock.fixed(NOW, ZoneOffset.UTC));
    final UUID id = UUID.randomUUID();
    CatalogIngestionRepository.Run run(int offset, String state) {
        return new CatalogIngestionRepository.Run(id, "ALL", "wikidata-direct-film-v1", "country-year-1985-v2", state,
                offset, offset / 20, offset, NOW, NOW, null, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
    @Test void resumesBeyondOneHundredAndCommitsEachBoundedPage() {
        when(repository.begin("ALL", false, NOW)).thenReturn(run(100, "PARTIAL"));
        when(client.discoverBatch(eq("ALL"), anyInt())).thenAnswer(call -> new WikidataClient.DiscoveryPage(List.of(), List.of(), call.<Integer>getArgument(1) + 20));
        when(repository.find(id)).thenReturn(run(120, "PARTIAL"), run(140, "PARTIAL"), run(160, "PARTIAL"), run(180, "PARTIAL"), run(200, "PARTIAL"));
        service.refresh("ALL", false);
        for (int offset = 100; offset < 200; offset += 20) verify(client).discoverBatch("ALL", offset);
        verify(repository, times(5)).commitPage(any(), any(), eq(NOW));
        verify(repository).release(id);
        assertThat(service.running()).isFalse();
    }
    @Test void failureRetainsTheLastCheckpointAndPersistsSourceBackoff() {
        when(repository.begin("ALL", false, NOW)).thenReturn(run(20, "PARTIAL"));
        when(client.discoverBatch("ALL", 20)).thenThrow(new HistoryProblem(503, "PRIVATE-UPSTREAM"));
        when(client.retryAt()).thenReturn(NOW.plusSeconds(3600));
        service.refresh("ALL", false);
        verify(repository).fail(id, NOW.plusSeconds(3600), NOW);
        verify(repository, never()).commitPage(any(), any(), any());
        verify(repository).release(id);
    }
    @Test void completionAndLocalLimitStopBeforeAnotherRequest() {
        for (String state : List.of("COMPLETE", "LIMITED")) {
            reset(repository, client);
            when(repository.begin("ALL", false, NOW)).thenReturn(run(0, "PARTIAL"));
            when(client.discoverBatch("ALL", 0)).thenReturn(new WikidataClient.DiscoveryPage(List.of(), List.of(), null));
            when(repository.find(id)).thenReturn(run(0, state));
            service.refresh("ALL", false);
            verify(client, times(1)).discoverBatch(anyString(), anyInt());
        }
    }
    @Test void completedRunDoesNotRestartImplicitlyAndInvalidScopeNeverReachesTheSource() {
        service.refresh("ALL", false);
        verifyNoInteractions(client);
        for (String scope : new String[]{null, "Q0", "ALL OR x", "Q1234567890123456"})
            assertThatThrownBy(() -> service.refresh(scope, false)).isInstanceOf(HistoryProblem.class);
        var disabled = new CatalogIngestionService(repository, client, preferences, false);
        assertThatThrownBy(() -> disabled.refresh("ALL", false)).isInstanceOf(HistoryProblem.class);
        verifyNoInteractions(client);
    }
}

package com.mayezer.streaminghistory.catalog;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static org.assertj.core.api.Assertions.*;

class CatalogServiceTest {
    static final Film FILM = new Film("Q900001", "Filme fictício", null, 2026, null, null, List.of(), List.of(), 17);
    static class Memory extends CatalogRepository {
        final Map<String, Snapshot> cache = new HashMap<>();
        int associations;
        Memory() { super(null); }
        @Override public Optional<Snapshot> snapshot(String id) { return Optional.ofNullable(cache.get(id)); }
        @Override public void save(Snapshot snapshot) { cache.put(snapshot.film().id(), snapshot); }
        @Override public UUID associate(String id, UUID target) { associations++; return target; }
    }
    final Memory repository = new Memory();
    final Stub client = new Stub();
    final CatalogService catalog = new CatalogService(client, repository, true);
    static class Stub extends WikidataClient {
        boolean failed;
        int requests;
        @Override public Film detail(String id) {
            requests++;
            if (failed) throw new HistoryProblem(503, "Falha fictícia");
            return FILM;
        }
        @Override public Search search(String title, int page) {
            requests++;
            if (failed) throw new HistoryProblem(503, "Falha fictícia");
            return new Search(List.of(FILM), true);
        }
    }
    @Test void freshDetailsAreCachedAndFailedRefreshPreservesExactSnapshot() {
        var first = catalog.detail(FILM.id(), false);
        assertThat(catalog.detail(FILM.id(), false)).isEqualTo(first);
        assertThat(client.requests).isOne();
        client.failed = true;
        var degraded = catalog.detail(FILM.id(), true);
        assertThat(degraded.snapshot()).isEqualTo(first.snapshot());
        assertThat(degraded.warning()).contains("preservados");
        assertThat(repository.snapshot(FILM.id()).orElseThrow()).isEqualTo(first.snapshot());
    }
    @Test void expiredDataRemainExplicitlyStaleOnSourceFailure() {
        Instant old = Instant.now().minus(Duration.ofDays(2));
        Snapshot cached = new Snapshot(FILM, old, old.plus(Duration.ofDays(1)));
        repository.save(cached);
        client.failed = true;
        var result = catalog.detail(FILM.id(), false);
        assertThat(result.snapshot()).isEqualTo(cached);
        assertThat(result.snapshot().stale()).isTrue();
        assertThat(result.warning()).isNotBlank();
    }
    @Test void noCacheAndFailedOrDisabledSourceNeverInventAResult() {
        client.failed = true;
        assertThatThrownBy(() -> catalog.detail(FILM.id(), false)).isInstanceOf(HistoryProblem.class);
        var disabled = new CatalogService(client, repository, false);
        assertThatThrownBy(() -> disabled.search("Título", null, 0)).hasMessageContaining("desativado");
    }
    @Test void searchesReuseCacheAndYearFilteringDoesNotInventTotals() {
        var first = catalog.search("Teste", 2026, 0);
        assertThat(catalog.search("Teste", 2026, 0)).isEqualTo(first);
        assertThat(client.requests).isOne();
        assertThat(first.items()).hasSize(1);
        assertThat(first.hasNext()).isTrue();
        assertThat(catalog.search("Teste", 2000, 0).items()).isEmpty();
    }
    @Test void malformedSearchAndIdAreRejectedBeforeRemoteRequests() {
        for (String id : List.of("Q0", "../Q1", "Q1?x", "https://example.com", "Q9999999999999999")) {
            assertThatThrownBy(() -> catalog.detail(id, false)).isInstanceOf(HistoryProblem.class);
        }
        assertThatThrownBy(() -> catalog.search("", null, 0)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> catalog.search("Filme", 0, 0)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> catalog.search("Filme", null, 100)).isInstanceOf(HistoryProblem.class);
        assertThat(client.requests).isZero();
    }
    @Test void selectionNeedsExplicitConfirmationAndPreviouslyInspectedIdentityWithoutHttp() {
        UUID target = UUID.randomUUID();
        assertThatThrownBy(() -> catalog.select(FILM.id(), target, false)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> catalog.select(FILM.id(), target, true)).isInstanceOf(HistoryProblem.class);
        assertThat(repository.associations).isZero();
        catalog.detail(FILM.id(), false);
        client.failed = true;
        assertThat(catalog.select(FILM.id(), target, true)).isEqualTo(target);
        assertThat(repository.associations).isOne();
        assertThat(client.requests).isOne();
    }
    @Test void frontendCacheReadsNeverFetchEvenWhenExpiredOrMissing() {
        assertThat(catalog.cachedSearch("Fictício", null, 0)).isEmpty();
        assertThat(catalog.cachedDetail(FILM.id())).isEmpty();
        assertThat(client.requests).isZero();
        var found = catalog.search("Fictício", null, 0);
        assertThat(catalog.cachedSearch(" Fictício ", null, 0).orElseThrow()).isEqualTo(found);
        Instant old = Instant.now().minusSeconds(172800);
        repository.save(new Snapshot(FILM, old, old.plusSeconds(86400)));
        assertThat(catalog.cachedDetail(FILM.id()).orElseThrow().stale()).isTrue();
        assertThat(client.requests).isOne();
        assertThatThrownBy(() -> catalog.cachedSearch("Fictício", null, 100)).isInstanceOf(HistoryProblem.class);
        assertThatThrownBy(() -> catalog.cachedDetail("bad-id")).isInstanceOf(HistoryProblem.class);
        assertThat(client.requests).isOne();
    }

}

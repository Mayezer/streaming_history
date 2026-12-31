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

class SynopsisServiceTest {
    final CatalogService catalog = mock(CatalogService.class);
    final WikidataClient wikidata = mock(WikidataClient.class);
    final WikipediaSynopsisClient wikipedia = mock(WikipediaSynopsisClient.class);
    final SynopsisRepository repository = mock(SynopsisRepository.class);
    final SynopsisService service = new SynopsisService(catalog, wikidata, wikipedia, repository, true);
    final String id = "Q9900701";
    final WikidataClient.WikipediaPage pt = new WikidataClient.WikipediaPage("pt", "Filme");
    final WikidataClient.WikipediaPage en = new WikidataClient.WikipediaPage("en", "Film");
    SynopsisServiceTest() {
        when(catalog.enabled()).thenReturn(true);
        when(catalog.cachedDetail(id)).thenReturn(Optional.of(mock(CatalogData.Snapshot.class)));
    }
    @Test void ordinaryReadsAndUnlinkedWorksNeverCallSources() {
        assertThat(service.local(id).state()).isEqualTo("UNKNOWN");
        assertThat(service.local(UUID.randomUUID().toString()).state()).isEqualTo("UNLINKED");
        verifyNoInteractions(wikidata, wikipedia);
    }
    @Test void prefersPortugueseAndUsesEnglishOnlyWhenPlotIsMissing() throws Exception {
        when(wikidata.wikipediaPages(id)).thenReturn(List.of(pt, en));
        when(wikipedia.fetch(id, pt)).thenReturn(Optional.empty());
        var source = new WikipediaSynopsisClient.Synopsis("A fictional plot.", "en", "Film", 123);
        when(wikipedia.fetch(id, en)).thenReturn(Optional.of(source));
        service.refresh(id); verify(repository).save(id, source);
        var order = inOrder(wikipedia); order.verify(wikipedia).fetch(id, pt); order.verify(wikipedia).fetch(id, en);
    }
    @Test void portugueseSuccessDoesNotFetchAnotherLanguage() throws Exception {
        when(wikidata.wikipediaPages(id)).thenReturn(List.of(pt, en));
        var source = new WikipediaSynopsisClient.Synopsis("Enredo fictício.", "pt", "Filme", 123);
        when(wikipedia.fetch(id, pt)).thenReturn(Optional.of(source));
        service.refresh(id); verify(repository).save(id, source); verify(wikipedia, never()).fetch(id, en);
    }
    @Test void providerFailureRetainsThePriorCopyWithHonestProvenanceAndStaleness() throws Exception {
        var now = Instant.now();
        var prior = new SynopsisRepository.Entry(new WikipediaSynopsisClient.Synopsis("Texto salvo.", "pt", "Filme", 123),
                now.minusSeconds(3600), now.plusSeconds(3600), now.minusSeconds(3600), "UNAVAILABLE");
        when(repository.find(id)).thenReturn(Optional.of(prior));
        when(wikidata.wikipediaPages(id)).thenThrow(new HistoryProblem(503, "Unavailable"));
        var view = service.refresh(id);
        assertThat(view.text()).isEqualTo("Texto salvo."); assertThat(view.stale()).isTrue();
        assertThat(view.sourceUrl()).isEqualTo("https://pt.wikipedia.org/w/index.php?oldid=123");
        verify(repository).state(id, "UNAVAILABLE");
    }
    @Test void missingAndUnlicensedSourcesRemainDistinct() throws Exception {
        when(wikidata.wikipediaPages(id)).thenReturn(List.of()); service.refresh(id); verify(repository).state(id, "MISSING");
        when(wikidata.wikipediaPages(id)).thenReturn(List.of(pt));
        when(wikipedia.fetch(id, pt)).thenThrow(new WikipediaSynopsisClient.Unlicensed());
        service.refresh(id); verify(repository).state(id, "UNLICENSED");
    }
    @Test void disabledCooldownAndInvalidIdentityPreventProviderCalls() {
        when(catalog.enabled()).thenReturn(false);
        assertThatThrownBy(() -> service.refresh(id)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(503));
        when(catalog.enabled()).thenReturn(true);
        when(repository.find(id)).thenReturn(Optional.of(new SynopsisRepository.Entry(null, null, null, Instant.now(), "MISSING")));
        assertThatThrownBy(() -> service.refresh(id)).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(429));
        assertThatThrownBy(() -> service.local("bad-id")).isInstanceOfSatisfying(HistoryProblem.class, p -> assertThat(p.status()).isEqualTo(400));
        verifyNoInteractions(wikidata, wikipedia);
    }
}

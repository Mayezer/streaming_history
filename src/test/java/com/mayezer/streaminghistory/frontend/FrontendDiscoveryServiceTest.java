package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.availability.AvailabilityData;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.recommendations.CandidateService;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FrontendDiscoveryServiceTest {
    final CandidateService candidates = mock(CandidateService.class);
    final AvailabilityService availability = mock(AvailabilityService.class);
    final FrontendDiscoveryService service = new FrontendDiscoveryService(candidates, availability);
    final Instant now = Instant.parse("2026-12-26T00:00:00Z");

    Ranking ranking(Mode mode, ModelStatus status) {
        var genre = new Named("Q123", "Gênero fictício");
        var film = new Film("Q999777201", "Homônimo fictício", null, 1985, null, null, List.of(genre), List.of(), 7, new ProductionCountries(List.of("Q155"), true));
        var candidate = new Candidate(new Snapshot(film, now.minusSeconds(86400), now), UUID.randomUUID(), 11, 0);
        var positive = new Contribution("gênero", genre, UUID.randomUUID(), "Origem", null, 2, .1, 1, 1, .2);
        var negative = new Contribution("gênero", genre, UUID.randomUUID(), "Outra origem", 0, 1, -1, 1, 1, -.1);
        var item = new Suggestion(candidate, .1, List.of(negative, positive), status == null ? List.of()
                : List.of(new ModelContribution("gênero", genre, -12.25)));
        return new Ranking(new Pool(List.of(candidate), 8, 3, new Refresh(now, now.minusSeconds(86400), "FAILURE"), now),
                List.of(item), mode, status == null ? "content-v1" : "ridge-v2-1234567890abcdef", status);
    }

    void prepare(Ranking ranking) {
        when(candidates.recommendations()).thenReturn(ranking);
        when(candidates.rewatchRecommendations()).thenReturn(ranking);
        when(candidates.interests(ranking.strategy())).thenReturn(Map.of("Q999777201", new Interest(UUID.randomUUID(), "Q999777201", .1, now)));
        when(candidates.automaticStatus()).thenReturn(new AutomaticStatus(true, "TRAINING", "Atualizando", null, now));
        when(availability.cached(List.of("Q999777201"))).thenReturn(Map.of("Q999777201",
                new AvailabilityData.View(null, null, false, false)));
    }

    @Test void allModesAndStrategySpecificInterestAndRealReasonsComeUnchangedFromJava() {
        for (Mode mode : Mode.values()) {
            var ranking = ranking(mode, null); prepare(ranking);
            var result = service.recommendations(false, 0);
            assertThat(result.mode()).isEqualTo(mode.name());
            assertThat(result.strategy()).isEqualTo(ranking.strategy());
            assertThat(result.items().getFirst().score()).isEqualTo(ranking.items().getFirst().score());
            assertThat(result.items().getFirst().ratingLabel()).isEqualTo("Deslike");
            assertThat(result.items().getFirst().interested()).isTrue();
            assertThat(result.items().getFirst().totals()).containsExactly(new FrontendRecommendations.Block("gênero", .1));
            assertThat(result.items().getFirst().reasons()).singleElement().satisfies(reason -> {
                assertThat(reason.title()).isEqualTo("Origem"); assertThat(reason.rated()).isFalse();
                assertThat(reason.ratingLabel()).isEqualTo("Sem avaliação"); assertThat(reason.viewings()).isEqualTo(2);
                assertThat(reason.value()).isEqualTo(.2);
            });
            assertThat(result.items().getFirst().metadata().stale()).isTrue();
            assertThat(result.items().getFirst().availability().known()).isFalse();
            assertThat(result.pool().stale()).isTrue(); assertThat(result.pool().refresh().failed()).isTrue();
            assertThat(result.pool().unresolved()).isEqualTo(3);
            assertThat(result.learning().state()).isEqualTo("TRAINING");
        }
        verify(availability, never()).lookup(any());
        verify(candidates, never()).refresh();
    }

    @Test void modelStateAndSignedContributionsDoNotTurnIntoPersonalRatingsOrProbabilities() {
        for (String state : List.of("ACTIVE", "UPDATING", "STALE", "INVALID", "ABSENT")) {
            var status = new ModelStatus(state, "Estado real", "ridge-v2-1234567890abcdef", now, 13.5, 4, null, null);
            var ranking = ranking(Mode.TRAINED, status); prepare(ranking);
            var result = service.recommendations(true, 0);
            assertThat(result.model().state()).isEqualTo(state);
            assertThat(result.model().inUse()).isEqualTo(List.of("ACTIVE", "UPDATING").contains(state));
            assertThat(result.model().intercept()).isEqualTo(13.5);
            assertThat(result.items().getFirst().modelReasons().getFirst().value()).isEqualTo(-12.25);
            assertThat(result.items().getFirst().ratingLabel()).isEqualTo("Deslike");
        }
    }
}

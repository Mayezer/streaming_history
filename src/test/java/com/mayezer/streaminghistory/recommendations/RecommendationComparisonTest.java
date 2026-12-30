package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;

class RecommendationComparisonTest {
    static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    static final String VERSION = "ridge-v5-0123456789abcdef";

    static Pool pool(int size) {
        var items = IntStream.rangeClosed(1, size).mapToObj(n -> {
            var genres = n == 1 ? List.of(new Named("Q100", "Mesmo nome"), new Named("Q100", "Duplicado"))
                    : n == 2 ? List.of(new Named("Q101", "Mesmo nome"))
                    : n == 12 ? List.of(new Named("Q102", "Outro")) : List.<Named>of();
            var directors = n == 1 ? List.of(new Named("Q200", "Mesmo nome"))
                    : n == 2 ? List.of(new Named("Q200", "Mesmo nome"), new Named("Q201", "Mesmo nome"))
                    : n == 12 ? List.of(new Named("Q202", "Outro")) : List.<Named>of();
            var film = new Film("Q" + n, "<Filme homônimo>", null, 2026, null, null,
                    n == 3 ? null : genres, n == 3 ? null : directors, 1, new ProductionCountries(List.of("Q155"), true));
            return new Candidate(new Snapshot(film, NOW.minusSeconds(172800), NOW.minusSeconds(86400)), null, 0);
        }).toList();
        return new Pool(items, size, 2, new Refresh(NOW.minusSeconds(172800), NOW.minusSeconds(172800), "SOURCE_UNAVAILABLE"), NOW);
    }

    static Ranking content(Pool pool) {
        return new Ranking(pool, pool.items().stream().map(c -> new Suggestion(c, 0.5, List.of())).toList(), Mode.PERSONALIZED, "content-v3");
    }

    static Ranking trained(Pool pool, ModelStatus status) {
        var items = new ArrayList<>(content(pool).items());
        java.util.Collections.reverse(items);
        return new Ranking(pool, List.copyOf(items), items.isEmpty() ? Mode.EMPTY : Mode.TRAINED, VERSION, status);
    }

    @Test void comparesOnlyTheTopTenAndCountsIdentitiesInsteadOfLabelsOrOccurrences() {
        var pool = pool(12);
        var current = trained(pool, null);
        var baseline = content(pool);
        var result = RecommendationComparison.compare(current, baseline, GenreProfile.EMPTY);
        assertThat(result).isEqualTo(RecommendationComparison.compare(current, baseline, GenreProfile.EMPTY));
        assertThat(result.pool()).isSameAs(pool);
        assertThat(result.activeStrategy()).isEqualTo(VERSION);
        assertThat(result.strategies()).extracting(RecommendationComparison.Strategy::version)
                .containsExactly(VERSION, "content-v3", "general-id-v1");
        var model = result.strategies().getFirst();
        assertThat(model.items()).hasSize(10).extracting(s -> s.candidate().snapshot().film().id())
                .containsExactly("Q12", "Q11", "Q10", "Q9", "Q8", "Q7", "Q6", "Q5", "Q4", "Q3");
        assertThat(model.sharedWithContent()).isEqualTo(8);
        assertThat(model.genres()).isOne();
        assertThat(model.directors()).isOne();
        assertThat(model.withoutGenres()).isEqualTo(9);
        assertThat(model.withoutDirectors()).isEqualTo(9);
        var content = result.strategies().get(1);
        assertThat(content.sharedWithContent()).isEqualTo(10);
        assertThat(content.genres()).isEqualTo(2);
        assertThat(content.directors()).isEqualTo(2);
        assertThat(content.withoutGenres()).isEqualTo(8);
        assertThat(content.withoutDirectors()).isEqualTo(8);
        assertThat(result.strategies().getLast().items()).extracting(s -> s.candidate().snapshot().film().id())
                .containsExactly("Q1", "Q10", "Q11", "Q12", "Q2", "Q3", "Q4", "Q5", "Q6", "Q7");
        assertThat(result.strategies().getLast().sharedWithContent()).isEqualTo(8);
        assertThat(current.items()).hasSize(12);
        assertThat(baseline.items()).hasSize(12);
    }

    @Test void fewerThanTenCandidatesUseTheActualCountWithoutPaddingOrPercentages() {
        var pool = pool(2);
        var result = RecommendationComparison.compare(trained(pool, null), content(pool), GenreProfile.EMPTY);
        assertThat(result.strategies()).allSatisfy(s -> {
            assertThat(s.items()).hasSize(2);
            assertThat(s.sharedWithContent()).isEqualTo(2);
        });
    }

    @Test void fallbackStatesDoNotPresentTheBaselineAsATrainedModelOrInventMetrics() {
        var pool = pool(2);
        var baseline = content(pool);
        for (String state : List.of("ABSENT", "STALE", "INVALID")) {
            var status = new ModelStatus(state, "Baseline em uso.", null, null, null, 0, null, null);
            var current = new Ranking(pool, baseline.items(), baseline.mode(), baseline.strategy(), status);
            var result = RecommendationComparison.compare(current, baseline, GenreProfile.EMPTY);
            assertThat(result.modelStatus()).isSameAs(status);
            assertThat(result.strategies()).extracting(RecommendationComparison.Strategy::version)
                    .containsExactly("content-v3", "general-id-v1");
        }
    }

    @Test void emptyPoolKeepsTheActiveVersionVisibleWithoutInventingCandidates() {
        var pool = pool(0);
        var result = RecommendationComparison.compare(trained(pool, null), content(pool), GenreProfile.EMPTY);
        assertThat(result.strategies()).hasSize(3).allSatisfy(s -> {
            assertThat(s.items()).isEmpty();
            assertThat(s.sharedWithContent()).isZero();
            assertThat(s.genres()).isZero();
            assertThat(s.directors()).isZero();
        });
    }
}

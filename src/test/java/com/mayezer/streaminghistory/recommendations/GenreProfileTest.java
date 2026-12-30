package com.mayezer.streaminghistory.recommendations;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.mayezer.streaminghistory.recommendations.ContentRankingTest.*;
import com.mayezer.streaminghistory.catalog.CatalogData.Named;

class GenreProfileTest {
    static final Named COMEDY = new Named("Q157443", "Comédia");

    @Test void declaredGenresWorkWithoutHistoryAndDoNotExcludeOtherGenresOrInventEvidence() {
        var ranking = ContentRanking.rank(pool(film("Q1", List.of(DRAMA), List.of()),
                film("Q2", List.of(COMEDY), List.of())), List.of(), GenreProfile.INITIAL);
        assertThat(ids(ranking)).containsExactly("Q2", "Q1");
        var first = ranking.items().getFirst();
        assertThat(first.score()).isEqualTo(0.325);
        assertThat(first.contributions()).isEmpty();
        assertThat(first.reasons()).isEmpty();
        assertThat(first.modelContributions()).singleElement().satisfies(c -> {
            assertThat(c.block()).isEqualTo("preferência declarada");
            assertThat(c.value()).isEqualTo(first.score());
        });
        assertThat(ranking.mode()).isEqualTo(com.mayezer.streaminghistory.recommendations.CandidateData.Mode.PERSONALIZED);
    }

    @Test void explicitRatingsWeakenOrStrengthenThePriorWhileUnratedRewatchesDoNotDecayIt() {
        var candidate = pool(film("Q1", List.of(COMEDY), List.of()));
        var negative = IntStream.rangeClosed(2, 11).mapToObj(i -> evidence(film("Q" + i, List.of(COMEDY), List.of()), 0)).toList();
        var positive = negative.stream().map(e -> evidence(e.film(), 100)).toList();
        var low = ContentRanking.rank(candidate, negative, GenreProfile.INITIAL).items().getFirst();
        var high = ContentRanking.rank(candidate, positive, GenreProfile.INITIAL).items().getFirst();
        assertThat(low.score()).isNegative();
        assertThat(high.score()).isGreaterThan(0.325);
        assertThat(low.modelContributions().getFirst().value()).isCloseTo(0.325 * 3 / 13, within(1e-12));
        var unrated = ContentRanking.rank(candidate, List.of(evidence(negative.getFirst().film(), null, TODAY, TODAY)), GenreProfile.INITIAL).items().getFirst();
        assertThat(unrated.modelContributions().getFirst().value()).isEqualTo(0.325);
        assertThat(unrated.contributions()).allSatisfy(c -> assertThat(c.value()).isZero());
        assertThat(ContentRanking.rank(candidate, List.of(), GenreProfile.EMPTY).items().getFirst().score()).isZero();
    }

    @Test void profileRejectsWrongVersionsDuplicateIdsTypesAliasesAndInvalidIdentifiers() {
        for (var genres : List.of(List.of("Q157443", "Q157443"), List.of("Q2678111"), List.of("invalid")))
            assertThatThrownBy(() -> new GenreProfile(GenreProfile.VERSION, genres)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GenreProfile("old", List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(new GenreProfile(GenreProfile.VERSION, List.of("Q471839", "Q157443")).genres()).isSorted();
    }
}

package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;

class ContentRankingTest {
    static final double GENRE = 0.65 * (1.0 / 1.5);
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 12, 21);
    static final Named SCIENCE = new Named("Q900010", "Ficção científica");
    static final Named DRAMA = new Named("Q900011", "Drama");
    static final Named DIRECTOR = new Named("Q900012", "Direção fictícia");

    static Film film(String id, List<Named> genres, List<Named> directors) {
        return new Film(id, "Fictício " + id, null, 1985, null, null, genres, directors, 1, new ProductionCountries(List.of("Q155"), true));
    }
    static Film science(String id) { return film(id, List.of(SCIENCE), List.of()); }
    static Pool pool(Film... films) {
        return new Pool(java.util.Arrays.stream(films).map(f ->
                new Candidate(new Snapshot(f, NOW, NOW.plusSeconds(86400)), null, 0)).toList(), films.length, 0, null, NOW);
    }
    static Evidence evidence(Film film, Integer score, LocalDate... dates) {
        return new Evidence(UUID.nameUUIDFromBytes(film.id().getBytes(java.nio.charset.StandardCharsets.UTF_8)), film, score, List.of(dates));
    }
    static Suggestion first(Evidence item) { return ContentRanking.rank(pool(science("Q900001")), List.of(item)).items().getFirst(); }
    static List<String> ids(Ranking ranking) { return ranking.items().stream().map(s -> s.candidate().snapshot().film().id()).toList(); }

    @Test void fiveThousandRewatchCandidatesShareProfileWithoutExhaustingTheTestHeap() {
        var history = new java.util.ArrayList<Evidence>();
        var candidates = new java.util.ArrayList<Candidate>();
        for (int i = 1; i <= 5000; i++) {
            var source = film("Q" + (700000 + i), List.of(SCIENCE), List.of(DIRECTOR));
            Integer score = switch (i % 6) { case 0 -> null; case 1 -> 0; case 2 -> 20;
                case 3 -> 50; case 4 -> 80; default -> 100; };
            history.add(new Evidence(new UUID(0, i), source, score, Collections.nCopies(5, TODAY)));
            candidates.add(new Candidate(new Snapshot(source, NOW, NOW.plusSeconds(86400)), new UUID(0, i), 0, score));
        }
        var expected = ContentRanking.rank(pool(candidates.getFirst().snapshot().film()), history).items().getFirst();
        var ranking = ContentRanking.rank(new Pool(candidates, 5000, 0, null, NOW), history);
        assertThat(ranking.items()).hasSize(5000).allSatisfy(item -> {
            assertThat(item.score()).isEqualTo(expected.score());
            assertThat(item.contributions()).hasSize(expected.contributions().size());
        });
        assertThat(ranking.items().getFirst().reasons()).isEqualTo(expected.reasons());
        assertThat(ranking.items().getLast().reasons()).isEqualTo(expected.reasons());
        assertThat(ids(ranking)).isSorted();
    }

    @Test void sharedTermsStayImmutableAndPreserveFullSignedValuesAndCandidateLabels() {
        var candidateGenre = new Named(SCIENCE.id(), "Nome no candidato");
        var candidate = film("Q900001", List.of(candidateGenre), List.of(DIRECTOR));
        var result = ContentRanking.rank(pool(candidate), List.of(evidence(science("Q900020"), 100),
                evidence(science("Q900021"), 0), evidence(film("Q900022", List.of(), List.of(DIRECTOR)), 100)))
                .items().getFirst();
        assertThat(result.contributions()).hasSize(2);
        assertThat(result.contributions().stream().mapToDouble(Contribution::value).sum()).isEqualTo(result.score());
        assertThat(result.contributions()).filteredOn(c -> c.block().equals("gênero"))
                .allSatisfy(c -> assertThat(c.feature()).isEqualTo(candidateGenre));
        assertThat(result.contributions()).extracting(Contribution::value).containsExactlyInAnyOrder(GENRE / 2, -GENRE / 2);
        assertThatThrownBy(() -> result.contributions().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.contributions().get(-1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> result.contributions().get(3)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test void unknownViewingDatesCountWithoutAssumingRecency() {
        var unknown = new Evidence(UUID.randomUUID(), science("Q900020"), 100, Collections.singletonList(null));
        var result = first(unknown);
        assertThat(result.score()).isFinite();
        assertThat(result.reasons()).singleElement().satisfies(reason -> {
            assertThat(reason.viewings()).isOne();
            assertThat(reason.recency()).isEqualTo(1);
        });
    }

    @Test void sciencePreferenceChangesTheGeneralOrderOnExactlyTheSamePool() {
        var candidates = pool(science("Q900003"), film("Q900001", List.of(DRAMA), List.of()));
        var general = ContentRanking.rank(candidates, List.of());
        var personal = ContentRanking.rank(candidates, List.of(evidence(science("Q900020"), 95, TODAY)));
        assertThat(ids(general)).containsExactly("Q900001", "Q900003");
        assertThat(ids(personal)).containsExactly("Q900003", "Q900001");
        assertThat(personal.pool()).isSameAs(general.pool());
        assertThat(personal.mode()).isEqualTo(Mode.PERSONALIZED);
        assertThat(personal.strategy()).isEqualTo("content-v3");
        assertThat(personal.items().getFirst().reasons()).singleElement().satisfies(reason -> {
            assertThat(reason.feature()).isEqualTo(SCIENCE);
            assertThat(reason.scoreTenths()).isEqualTo(95);
            assertThat(reason.title()).isEqualTo("Fictício Q900020");
        });
    }

    @Test void zeroLowNeutralAndMissingRatingsAreDifferentSignals() {
        var source = science("Q900020");
        assertThat(first(evidence(source, 0, TODAY)).score()).isNegative();
        assertThat(first(evidence(source, 40, TODAY)).score()).isNegative();
        assertThat(first(evidence(source, 50, TODAY)).score()).isZero();
        var unrated = first(evidence(source, null, TODAY));
        assertThat(unrated.score()).isPositive().isLessThan(first(evidence(source, 95, TODAY)).score());
        assertThat(unrated.reasons()).allSatisfy(reason -> {
            assertThat(reason.signal()).isEqualTo(0.1);
            assertThat(reason.scoreTenths()).isNull();
        });
    }

    @Test void weakUnratedConsumptionIsComparedWithUZeroWithoutTreatingItAsDislike() {
        var candidates = pool(science("Q900003"), film("Q900001", List.of(DRAMA), List.of()));
        var history = List.of(evidence(science("Q900020"), null, TODAY));
        assertThat(ids(ContentRanking.rank(candidates, history))).containsExactly("Q900003", "Q900001");
        var withoutWeakSignal = ContentRanking.rank(candidates, history, 0);
        assertThat(ids(withoutWeakSignal)).containsExactly("Q900001", "Q900003");
        assertThat(withoutWeakSignal.mode()).isEqualTo(Mode.GENERAL);
        assertThat(withoutWeakSignal.items()).allSatisfy(s -> assertThat(s.score()).isZero());
    }

    @Test void repetitionsSaturateAndNeverTurnANegativeRatingPositive() {
        var source = science("Q900020");
        var repeated = new Evidence(UUID.randomUUID(), source, 100, Collections.nCopies(100, TODAY));
        var many = new Evidence(repeated.movieId(), source, 100, Collections.nCopies(1000, TODAY));
        assertThat(first(repeated).score()).isGreaterThan(first(evidence(source, 100, TODAY)).score());
        assertThat(first(many).score()).isEqualTo(first(repeated).score()).isCloseTo(0.65, within(1e-12));
        var negative = new Evidence(repeated.movieId(), source, 0, repeated.dates());
        assertThat(first(negative).score()).isEqualTo(-first(repeated).score());
        assertThat(first(negative).reasons()).isEmpty();
    }

    @Test void recencyUsesEveryRealDateAndRetainsOldPreferences() {
        var source = science("Q900020");
        var recent = first(evidence(source, 100, TODAY, TODAY));
        var mixed = first(evidence(source, 100, TODAY.minusDays(3650), TODAY));
        var old = first(evidence(source, 100, TODAY.minusDays(3650), TODAY.minusDays(3650)));
        assertThat(recent.score()).isGreaterThan(mixed.score());
        assertThat(mixed.score()).isGreaterThan(old.score());
        assertThat(old.contributions().getFirst().recency()).isGreaterThanOrEqualTo(0.5);
        assertThat(first(evidence(source, 100, TODAY.plusDays(100))).score())
                .isEqualTo(first(evidence(source, 100, TODAY)).score());
        assertThat(first(evidence(source, 100, LocalDate.MIN)).score()).isFinite().isPositive();
    }

    @Test void isolatedRatingIsUsableWithoutFabricatingAViewingOrDate() {
        var result = first(evidence(science("Q900020"), 100));
        assertThat(result.score()).isEqualTo(GENRE);
        assertThat(result.reasons()).singleElement().satisfies(reason -> {
            assertThat(reason.viewings()).isZero();
            assertThat(reason.repetition()).isOne();
            assertThat(reason.recency()).isOne();
        });
    }

    @Test void normalizesEachBlockOnBothSidesAndIgnoresDuplicateFeatureIds() {
        var source = film("Q900020", List.of(SCIENCE, DRAMA, SCIENCE), List.of(DIRECTOR));
        var candidate = film("Q900001", List.of(SCIENCE, DRAMA, DRAMA), List.of(DIRECTOR, DIRECTOR));
        var result = ContentRanking.rank(pool(candidate), List.of(evidence(source, 100))).items().getFirst();
        assertThat(result.score()).isCloseTo(GENRE / 2 * 20 / 19, within(1e-12));
        assertThat(result.contributions()).hasSize(3);
        assertThat(result.contributions().stream().mapToDouble(Contribution::value).sum()).isEqualTo(result.score());
        assertThat(result.contributions()).filteredOn(c -> c.block().equals("gênero"))
                .allSatisfy(c -> assertThat(c.value()).isEqualTo(GENRE / 4));
        assertThat(first(evidence(film("Q900020", List.of(SCIENCE, DRAMA), List.of()), 100)).score()).isEqualTo(GENRE / 2);
        assertThat(ContentRanking.rank(pool(candidate), List.of(evidence(science("Q900020"), 100)))
                .items().getFirst().score()).isEqualTo(GENRE / 2);
    }

    @Test void missingMetadataAndEqualLabelsDoNotCreateSharedFeatures() {
        var otherId = new Named("Q900099", SCIENCE.label());
        var evidence = List.of(evidence(film("Q900020", List.of(otherId), List.of(SCIENCE)), 100));
        var result = ContentRanking.rank(pool(science("Q900001")), evidence);
        assertThat(result.mode()).isEqualTo(Mode.GENERAL);
        assertThat(result.items().getFirst().score()).isZero();
        assertThat(first(evidence(film("Q900020", null, null), 100)).score()).isZero();
    }

    @Test void cancellingOrNegativeContributionsNeverProducePositiveExplanations() {
        var history = List.of(evidence(science("Q900020"), 100), evidence(science("Q900021"), 0));
        var cancelled = ContentRanking.rank(pool(science("Q900001")), history);
        assertThat(cancelled.mode()).isEqualTo(Mode.INSUFFICIENT);
        assertThat(cancelled.items().getFirst().score()).isZero();
        assertThat(cancelled.items().getFirst().contributions()).hasSize(2);
        assertThat(cancelled.items().getFirst().reasons()).isEmpty();
        var negative = ContentRanking.rank(pool(science("Q900001"), film("Q900003", List.of(DRAMA), List.of())),
                List.of(history.getLast()));
        assertThat(ids(negative)).containsExactly("Q900003", "Q900001");
        assertThat(negative.mode()).isEqualTo(Mode.INSUFFICIENT);
    }

    @Test void reasonsAreTheLargestActualPositiveTermsAndScoreIncludesNegativeTerms() {
        var candidate = film("Q900001", List.of(SCIENCE), List.of(DIRECTOR));
        var source = film("Q900020", List.of(SCIENCE), List.of(DIRECTOR));
        var result = ContentRanking.rank(pool(candidate), List.of(evidence(source, 100),
                evidence(science("Q900021"), 90), evidence(science("Q900022"), 80),
                evidence(science("Q900023"), 40))).items().getFirst();
        assertThat(result.reasons()).hasSize(3).allSatisfy(c -> {
            assertThat(result.contributions()).contains(c);
            assertThat(c.value()).isPositive();
        });
        assertThat(result.reasons()).extracting(Contribution::value).containsExactly(GENRE / 4, .65 * .8 * (1.0 / 1.5) / 4, .65 * .6 * (1.0 / 1.5) / 4);
        assertThat(result.score()).isCloseTo(GENRE * 2.2 / 4 * 20 / 19, within(1e-12));
    }

    @Test void noPoolNoSignalsAndTiesHaveExplicitDeterministicResults() {
        assertThat(ContentRanking.rank(pool(), List.of()).mode()).isEqualTo(Mode.EMPTY);
        var candidates = pool(science("Q900003"), science("Q900001"));
        var general = ContentRanking.rank(candidates, List.of());
        assertThat(general.mode()).isEqualTo(Mode.GENERAL);
        assertThat(ids(general)).containsExactly("Q900001", "Q900003");
        var positive = evidence(science("Q900020"), 100, TODAY);
        var negative = evidence(science("Q900021"), 20, TODAY.minusDays(365));
        var ranking = ContentRanking.rank(candidates, List.of(positive, negative));
        var reversed = pool(science("Q900001"), science("Q900003"));
        assertThat(ContentRanking.rank(reversed, List.of(negative, positive)).items()).isEqualTo(ranking.items());
        assertThat(ranking.items()).allSatisfy(s -> assertThat(s.score()).isFinite());
    }

    @Test void subgenresAreDistinctAndDirectorCannotCreateOrReverseAffinity() {
        var type = new Named("Q853630", "Slasher");
        var alias = new Named("Q12336042", "Slasher");
        var film = film("Q1", List.of(SCIENCE, type, alias), List.of(DIRECTOR));
        var history = new java.util.ArrayList<Evidence>();
        history.add(evidence(film, 100));
        for (int i = 10; i < 200; i++) history.add(evidence(film("Q" + i, List.of(), List.of(DIRECTOR)), 0));
        var full = ContentRanking.rank(pool(film), history).items().getFirst();
        assertThat(full.contributions()).filteredOn(c -> c.block().equals("tipo")).singleElement()
                .satisfies(c -> assertThat(c.value()).isCloseTo(.30 / 1.5, within(1e-12)));
        assertThat(full.score()).isCloseTo(.95 / 1.5 - .05 * 189 / 191 / 1.5, within(1e-12));
        var only = film("Q3", List.of(), List.of(DIRECTOR));
        assertThat(ContentRanking.rank(pool(only), history).items().getFirst().score()).isZero();
        var weak = film("Q4", List.of(type), List.of(DIRECTOR));
        assertThat(ContentRanking.rank(pool(weak), history).items().getFirst().score())
                .isCloseTo(.30 / 1.5 * 18 / 19, within(1e-12));
    }

    @Test void diversityChecksEveryCodirectorAndPreservesTheTailOnlyAfterTen() {
        var co = new Named("Q123", "Co");
        var films = new java.util.ArrayList<Film>();
        for (int i = 10; i < 14; i++) films.add(film("Q" + i, List.of(), List.of(co, DIRECTOR, DIRECTOR)));
        films.add(film("Q14", List.of(), List.of(co)));
        var shortList = DirectorDiversity.apply(ContentRanking.rank(pool(films.toArray(Film[]::new)), List.of()));
        assertThat(ids(shortList)).containsExactly("Q10", "Q11");
        assertThat(shortList.diversity().withheld()).isEqualTo(3);
        for (int i = 15; i < 42; i++) films.add(science("Q" + i));
        var result = DirectorDiversity.apply(ContentRanking.rank(pool(films.toArray(Film[]::new)), List.of()));
        assertThat(ids(result)).hasSize(32).doesNotHaveDuplicates()
                .startsWith("Q10", "Q11", "Q15", "Q16", "Q17", "Q18", "Q19", "Q20", "Q21", "Q22", "Q12", "Q13", "Q14", "Q23");
        assertThat(result.diversity().moved()).isEqualTo(8);
        assertThat(result.diversity().maxPerDirector()).isEqualTo(2);
        assertThat(result.items().get(2).rawPosition()).isEqualTo(6);
    }
}

package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import tools.jackson.databind.json.JsonMapper;
import static com.mayezer.streaminghistory.recommendations.TrainingDataset.*;
import static org.assertj.core.api.Assertions.*;

class TrainingDatasetTest {
    static final ProductionCountries COUNTRIES = new ProductionCountries(List.of("Q155"), true);
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    static final LocalDate DATE = LocalDate.of(2026, 12, 1);
    static Personal personal(int id, Integer rating, List<LocalDate> dates, boolean dismissed) {
        return new Personal(new UUID(0, id), "Q" + id, rating, rating == null ? null : NOW, dates, dismissed);
    }
    static Metadata metadata(int id) { return new Metadata("Q" + id, 1, NOW, NOW.plusSeconds(86400), List.of("Q10"), List.of(), 1985, COUNTRIES); }

    @Test void unknownDatesRemainNullInTheCanonicalSnapshotAndExcludeWatchedCandidates() {
        var p = personal(1, 75, java.util.Arrays.asList(DATE, null), false);
        var d = prepare(new Inputs(List.of(p), List.of(metadata(1)), List.of("Q1"), 0), NOW);
        assertThat(d.inputs().personal().getFirst().dates()).containsExactly(null, DATE);
        assertThat(d.coverage().eligibleCandidates()).isZero();
        var json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(d)).contains("\"dates\":[null,\"2026-12-01\"]");
    }
    static Inputs fixture(int count) {
        return new Inputs(IntStream.rangeClosed(1, count).mapToObj(i -> personal(i, i * 10, List.of(DATE), false)).toList(),
                IntStream.rangeClosed(1, count).mapToObj(TrainingDatasetTest::metadata).toList(), List.of("Q1", "Q2"), 0);
    }

    @Test void zeroIsALabelWhileUnratedViewingAndDismissalAreNot() {
        var data = prepare(new Inputs(List.of(personal(1, 0, List.of(DATE, DATE), false),
                personal(2, null, List.of(DATE), false), personal(3, null, List.of(), true),
                personal(4, 100, List.of(), false)), IntStream.rangeClosed(1, 4).mapToObj(TrainingDatasetTest::metadata).toList(),
                List.of("Q1", "Q2", "Q3", "Q4"), 7), NOW);
        assertThat(data.coverage().eligibleLabels()).isEqualTo(2);
        assertThat(data.coverage().zeroRatings()).isOne();
        assertThat(data.coverage().unratedViewed()).isOne();
        assertThat(data.coverage().ratingDistribution()).containsEntry(0, 1L).containsEntry(100, 1L);
        assertThat(data.coverage().eligibleCandidates()).isZero();
        assertThat(data.split().train()).containsExactlyInAnyOrder("Q1", "Q4");
        assertThat(data.inputs().personal().getFirst().dates()).containsExactly(DATE, DATE);
        assertThat(data.inputs().unresolvedImports()).isEqualTo(7);
    }

    @Test void coverageAccountsForEveryRatedExclusionAndMissingBlockWithoutInventingFeatures() {
        var noIdentity = new Personal(new UUID(0, 1), null, 0, NOW, List.of(), false);
        var empty = new Metadata("Q3", 1, NOW.minusSeconds(90000), NOW.minusSeconds(1), List.of(), List.of(), null, COUNTRIES);
        var data = prepare(new Inputs(List.of(noIdentity, personal(2, 20, List.of(), false),
                personal(3, 30, List.of(), false), personal(4, 40, List.of(), false)), List.of(empty, metadata(4)), List.of(), 0), NOW);
        assertThat(data.coverage().rated()).isEqualTo(2);
        assertThat(data.inputs().omissions().pending()).isEqualTo(2);
        assertThat(data.coverage().ratedWithoutIdentity()).isOne();
        assertThat(data.coverage().ratedWithoutMetadata()).isOne();
        assertThat(data.coverage().ratedWithoutFeatures()).isOne();
        assertThat(data.coverage().missingGenres()).isOne();
        assertThat(data.coverage().missingDirectors()).isEqualTo(2);
        assertThat(data.coverage().staleMetadata()).isOne();
        assertThat(data.coverage().eligibleLabels()).isOne();
    }

    @Test void partitionsAreDisjointCompleteStableAndIndependentOfRatingsAndSessionCounts() {
        var inputs = fixture(10);
        var original = prepare(inputs, NOW);
        assertThat(original.split().train()).hasSize(6);
        assertThat(original.split().validation()).hasSize(2).doesNotContainAnyElementsOf(original.split().train());
        assertThat(original.split().test()).hasSize(2).doesNotContainAnyElementsOf(original.split().train())
                .doesNotContainAnyElementsOf(original.split().validation());
        var combined = new ArrayList<>(original.split().train());
        combined.addAll(original.split().validation()); combined.addAll(original.split().test());
        assertThat(combined).containsExactlyInAnyOrderElementsOf(inputs.personal().stream().map(Personal::externalId).toList());
        var changed = inputs.personal().stream().map(p -> new Personal(p.movieId(), p.externalId(), 0,
                NOW, List.of(DATE, DATE, DATE), p.notInterested())).toList();
        assertThat(prepare(new Inputs(changed, inputs.catalog(), inputs.poolIds(), 0), NOW).split()).isEqualTo(original.split());
        assertThat(original.blocked()).isFalse();
    }

    @Test void canonicalHashIgnoresInputOrderGenerationTimeAndDuplicateFeatures() {
        var inputs = fixture(5);
        var reversed = new ArrayList<>(inputs.personal()); Collections.reverse(reversed);
        var catalog = inputs.catalog().reversed().stream().map(m -> new Metadata(m.externalId(), m.revision(),
                m.fetchedAt(), m.expiresAt(), List.of("Q10", "Q10"), m.directors(), m.confirmedYear(), COUNTRIES)).toList();
        var a = prepare(inputs, NOW);
        var b = prepare(new Inputs(reversed, catalog, List.of("Q2", "Q1", "Q1"), 0), NOW.plusSeconds(172800));
        assertThat(a.snapshotSha256()).matches("[a-f0-9]{64}").isEqualTo(b.snapshotSha256());
        assertThat(a.inputs()).isEqualTo(b.inputs());
        assertThat(a.generatedAt()).isNotEqualTo(b.generatedAt());
        assertThat(a.split()).isEqualTo(b.split());
    }

    @Test void relevantInputChangesInvalidateTheFingerprint() {
        var input = fixture(5);
        var hash = prepare(input, NOW).snapshotSha256();
        assertThat(prepare(new Inputs(input.personal(), input.catalog(), List.of("Q1"), 0), NOW).snapshotSha256()).isNotEqualTo(hash);
        assertThat(prepare(new Inputs(input.personal(), input.catalog(), input.poolIds(), 1), NOW).snapshotSha256()).isNotEqualTo(hash);
        for (var replacement : List.of(personal(1, 0, List.of(DATE), false), personal(1, 10, List.of(DATE, DATE), false),
                personal(1, 10, List.of(DATE), true), personal(1, null, List.of(DATE), false))) {
            var people = new ArrayList<>(input.personal()); people.set(0, replacement);
            assertThat(prepare(new Inputs(people, input.catalog(), input.poolIds(), 0), NOW).snapshotSha256()).isNotEqualTo(hash);
        }
        var changed = new ArrayList<>(input.catalog());
        changed.set(0, new Metadata("Q1", 2, NOW, NOW.plusSeconds(86400), List.of("Q20"), List.of(), 1985, COUNTRIES));
        assertThat(prepare(new Inputs(input.personal(), changed, input.poolIds(), 0), NOW).snapshotSha256()).isNotEqualTo(hash);
    }

    @Test void emptyDataAndConstantTrainingLabelsGiveExplicitBlockers() {
        var empty = prepare(new Inputs(List.of(), List.of(), List.of(), 0), NOW);
        assertThat(empty.blocked()).isTrue();
        assertThat(empty.blockers()).anyMatch(s -> s.contains("Nenhuma nota")).anyMatch(s -> s.contains("não vazios"));
        var input = fixture(10);
        var constant = input.personal().stream().map(p -> new Personal(p.movieId(), p.externalId(), 50, NOW, p.dates(), false)).toList();
        assertThat(prepare(new Inputs(constant, input.catalog(), input.poolIds(), 0), NOW).blockers())
                .anyMatch(s -> s.contains("notas do treino não variam"));
        assertThat(prepare(fixture(2), NOW).blocked()).isTrue();
    }

    @Test void heldOutLabelsDoNotDecideTrainingVariationOrVocabulary() {
        var input = fixture(10);
        var split = prepare(input, NOW).split();
        var labels = input.personal().stream().map(p -> new Personal(p.movieId(), p.externalId(),
                split.train().contains(p.externalId()) ? 50 : p.scoreTenths(), NOW, p.dates(), false)).toList();
        var result = prepare(new Inputs(labels, input.catalog(), input.poolIds(), 0), NOW);
        assertThat(result.blockers()).anyMatch(s -> s.contains("notas do treino não variam"));
        assertThat(result.protocol().preprocessing()).contains("somente do treino", "desconhecidas ignoradas");
        assertThat(result.protocol().limitations()).anyMatch(s -> s.contains("sem avaliação temporal"));
    }

    @Test void serializedContractIsVersionedPrivateAndKeepsProvenanceWithoutAvailability() {
        var data = prepare(fixture(5), NOW);
        String json = JsonMapper.builder().build().writeValueAsString(data);
        assertThat(json).contains(FORMAT, PROTOCOL, "CC0-1.0", "ratingUpdatedAt", "scoreTenths", "snapshotSha256")
                .doesNotContain("user_title", "description", "streamingOptions", "apiKey", "password", "title", "platform");
        assertThat(data.permission().excludedSources()).contains("STREAMING_AVAILABILITY", "TMDB");
        assertThat(data.protocol().sampleWeight()).contains("Uniforme por obra");
    }
}

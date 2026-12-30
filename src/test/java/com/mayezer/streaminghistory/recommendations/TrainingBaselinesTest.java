package com.mayezer.streaminghistory.recommendations;

import java.util.ArrayList;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.catalog.CatalogData.ProductionCountries;
import tools.jackson.databind.json.JsonMapper;
import static com.mayezer.streaminghistory.recommendations.TrainingDataset.*;
import static com.mayezer.streaminghistory.recommendations.TrainingDatasetTest.*;
import static org.assertj.core.api.Assertions.*;

class TrainingBaselinesTest {
    @Test void filteredExperimentsExcludeEntireWorksAndKeepAnonymousCounts() {
        var source = fixture(10);
        var catalog = new ArrayList<>(source.catalog());
        var blocked = new ProductionCountries(List.of("Q155", "Q668"), true);
        catalog.add(new Metadata("Q991", 1, NOW, NOW.plusSeconds(86400), List.of("Q551"), List.of(), 2000, blocked));
        catalog.add(new Metadata("Q992", 1, NOW, NOW.plusSeconds(86400), List.of("Q552"), List.of(), 2000, null));
        catalog.add(metadata(101));
        var personal = new ArrayList<>(source.personal());
        personal.add(personal(991, 100, List.of(TrainingDatasetTest.DATE), false));
        var dataset = TrainingDataset.prepare(new Inputs(personal, catalog, List.of("Q991", "Q992", "Q101"), 0), NOW);
        var experiment = TrainingBaselines.prepare(dataset);
        assertThat(experiment.general()).containsExactly("Q101");
        assertThat(dataset.inputs().omissions()).isEqualTo(new Omissions(1, 1, 0, 0));
        assertThat(JsonMapper.builder().build().writeValueAsString(experiment))
                .doesNotContain("Q991", "Q992", "Q551", "Q552", "Q668", new java.util.UUID(0, 991).toString());
    }

    @Test void yearLimitsCandidateListsButDoesNotChangeRatedEvidenceOrSplits() {
        var input = fixture(10);
        var catalog = new ArrayList<>(input.catalog());
        catalog.set(0, new Metadata("Q1", 1, NOW, NOW.plusSeconds(86400), List.of("Q10"), List.of(), 1984, COUNTRIES));
        catalog.add(new Metadata("Q100", 1, NOW, NOW.plusSeconds(86400), List.of("Q10"), List.of(), 1984, COUNTRIES));
        catalog.add(metadata(101));
        catalog.add(new Metadata("Q102", 1, NOW, NOW.plusSeconds(86400), List.of("Q10"), List.of(), null, COUNTRIES));
        var data = TrainingDataset.prepare(new Inputs(input.personal(), catalog, List.of("Q1", "Q100", "Q101", "Q102"), 0), NOW);
        assertThat(data.split()).isEqualTo(TrainingDataset.prepare(input, NOW).split());
        assertThat(data.coverage().eligibleLabels()).isEqualTo(10);
        assertThat(data.inputs().poolIds()).containsExactly("Q101");
        assertThat(data.coverage().eligibleCandidates()).isOne();
        var experiment = TrainingBaselines.prepare(data);
        assertThat(experiment.general()).containsExactly("Q101");
        assertThat(experiment.contentV2()).extracting(TrainingBaselines.Score::externalId).containsExactly("Q101");
    }

    @Test void usesTheRealBaselineWithTrainingEvidenceAndTheSameEligiblePool() {
        var input = fixture(10);
        var catalog = new ArrayList<>(input.catalog());
        catalog.add(metadata(101)); catalog.add(metadata(102)); catalog.add(metadata(103));
        var personal = new ArrayList<>(input.personal());
        personal.add(personal(103, null, List.of(), true));
        personal.add(new Personal(new java.util.UUID(0, 104), null, 0, NOW, List.of(), false));
        var data = TrainingDataset.prepare(new Inputs(personal, catalog,
                List.of("Q1", "Q101", "Q102", "Q103", "Q999"), 0), NOW);
        var prepared = TrainingBaselines.prepare(data);
        assertThat(prepared.general()).containsExactly("Q101", "Q102");
        assertThat(prepared.contentV2()).extracting(TrainingBaselines.Score::externalId).containsExactly("Q101", "Q102");
        double expected = data.inputs().personal().stream().filter(p -> p.externalId() != null && data.split().train().contains(p.externalId()))
                .mapToDouble(p -> 0.65 / 1.5 / data.split().train().size() * (p.scoreTenths() - 50) / 50.0 * (1 + .25 * Math.log(2))
                        * (0.5 + 0.5 * Math.exp(-20.0 / 365))).sum();
        assertThat(prepared.contentV2()).allSatisfy(s -> assertThat(s.score()).isCloseTo(expected, within(1e-12)));
        var heldOutChanged = personal.stream().map(p -> p.externalId() != null && (data.split().validation().contains(p.externalId())
                || data.split().test().contains(p.externalId())) ? personal(Integer.parseInt(p.externalId().substring(1)),
                        0, p.dates(), p.notInterested()) : p).toList();
        var changed = TrainingDataset.prepare(new Inputs(heldOutChanged, catalog, data.inputs().poolIds(), 0), NOW);
        assertThat(TrainingBaselines.prepare(changed).contentV2()).isEqualTo(prepared.contentV2());
    }

    @Test void blocksInsufficientTamperedDuplicateAndIncompatibleData() {
        assertThatThrownBy(() -> TrainingBaselines.prepare(TrainingDataset.prepare(fixture(2), NOW)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("bloqueado");
        var data = TrainingDataset.prepare(fixture(10), NOW);
        var altered = new Dataset(data.format(), data.generatedAt(), "0".repeat(64), data.inputs(), data.permission(),
                data.protocol(), data.coverage(), data.split(), data.blockers());
        assertThatThrownBy(() -> TrainingBaselines.prepare(altered)).isInstanceOf(IllegalArgumentException.class);
        var people = new ArrayList<>(data.inputs().personal()); people.add(people.getFirst());
        var duplicate = new Dataset(data.format(), data.generatedAt(), data.snapshotSha256(),
                new Inputs(people, data.inputs().catalog(), List.of(), 0), data.permission(), data.protocol(),
                data.coverage(), data.split(), data.blockers());
        assertThatThrownBy(() -> TrainingBaselines.prepare(duplicate)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void emptyEligiblePoolIsReportedWithoutInventingCandidates() {
        var data = TrainingDataset.prepare(fixture(10), NOW);
        assertThat(TrainingBaselines.prepare(data).general()).isEmpty();
        assertThat(TrainingBaselines.prepare(data).contentV2()).isEmpty();
    }

    @Test void exportsPrivateJsonWithoutOverwritingAndRejectsAlteredRawFields(@TempDir Path directory) throws Exception {
        var json = JsonMapper.builder().build();
        var data = TrainingDataset.prepare(fixture(10), NOW);
        var source = directory.resolve("snapshot.json");
        var destination = directory.resolve("prepared.json");
        Files.writeString(source, json.writeValueAsString(data));
        TrainingBaselines.export(source, destination);
        assertThat(json.readValue(Files.readString(destination), TrainingBaselines.Prepared.class))
                .isEqualTo(TrainingBaselines.prepare(data));
        assertThat(Files.getPosixFilePermissions(destination))
                .isEqualTo(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        byte[] original = Files.readAllBytes(destination);
        assertThatThrownBy(() -> TrainingBaselines.export(source, destination)).isInstanceOf(java.nio.file.FileAlreadyExistsException.class);
        assertThat(Files.readAllBytes(destination)).isEqualTo(original);
        Files.writeString(source, Files.readString(source).replace("\"scoreTenths\":10", "\"scoreTenths\":10.5"));
        assertThatThrownBy(() -> TrainingBaselines.export(source, directory.resolve("bad.json"))).isInstanceOf(RuntimeException.class);
        assertThat(directory.resolve("bad.json")).doesNotExist();
        Files.writeString(source, json.writeValueAsString(data).replace("\"format\":", "\"format\":\"duplicate\",\"format\":"));
        assertThatThrownBy(() -> TrainingBaselines.export(source, directory.resolve("duplicate.json"))).isInstanceOf(RuntimeException.class);
        assertThat(directory.resolve("duplicate.json")).doesNotExist();
    }

    @Test void sharedFictionalFixtureMatchesTheCurrentJavaBaseline() throws Exception {
        var json = JsonMapper.builder().build();
        var prepared = json.readValue(Files.readString(Path.of("training/fixtures/experiment.json")), TrainingBaselines.Prepared.class);
        assertThat(TrainingBaselines.prepare(prepared.dataset())).isEqualTo(prepared);
    }
}

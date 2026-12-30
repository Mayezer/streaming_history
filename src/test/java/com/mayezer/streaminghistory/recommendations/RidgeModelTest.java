package com.mayezer.streaminghistory.recommendations;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import com.mayezer.streaminghistory.catalog.CatalogData.*;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;

class RidgeModelTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static JsonNode fixture() throws Exception { return JSON.readTree(Files.readAllBytes(Path.of("build/model-parity.json"))); }
    static ObjectNode artifact() throws Exception { return (ObjectNode) fixture().path("model"); }
    static byte[] raw(JsonNode artifact) { return JSON.writeValueAsBytes(artifact); }
    static RidgeModel read(JsonNode artifact) { var raw = raw(artifact); return RidgeModel.read(raw, RidgeModel.sha256(raw)); }
    static Film film(String id, List<String> genres, List<String> directors) {
        return new Film(id, "Fictício", null, 1985, null, null,
                genres.stream().map(g -> new Named(g, "<gênero>")).toList(),
                directors.stream().map(d -> new Named(d, "Direção fictícia")).toList(), 1, new ProductionCountries(List.of("Q155"), true));
    }
    static List<String> strings(JsonNode node) {
        return java.util.stream.StreamSupport.stream(node.spliterator(), false).map(JsonNode::asText).toList();
    }

    @Test void javaPredictionsMatchActualPythonRidgeWithinAbsoluteOneBillionth() throws Exception {
        var fixture = fixture();
        var model = read(fixture.path("model"));
        for (var example : fixture.path("cases")) {
            var film = film("Q1", strings(example.path("genres")), strings(example.path("directors")));
            assertThat(model.score(film)).isCloseTo(example.path("expected").asDouble(), within(1e-9));
            assertThat(model.intercept() + model.contributions(film).stream().mapToDouble(ModelContribution::value).sum())
                    .isCloseTo(model.score(film), within(1e-9));
        }
    }

    @Test void mergedCalibrationMatchesUnmergedPythonPredictions() throws Exception {
        var fixture = fixture();
        var model = read(fixture.path("calibratedModel"));
        for (var example : fixture.path("cases")) {
            var film = film("Q1", strings(example.path("genres")), strings(example.path("directors")));
            assertThat(model.score(film)).isCloseTo(example.path("calibratedExpected").asDouble(), within(1e-9));
        }
    }

    @Test void missingUnknownAndDuplicateFeaturesHaveHonestContributionsAndDeterministicTies() throws Exception {
        var model = read(artifact());
        var missing = film("Q2", List.of(), List.of());
        var unknown = film("Q1", List.of("Q9999999999999999999"), List.of());
        assertThat(model.contributions(unknown)).isEmpty();
        assertThat(model.score(missing)).isEqualTo(model.intercept());
        assertThat(model.score(unknown)).isEqualTo(model.intercept());
        var pool = new Pool(List.of(new Candidate(new Snapshot(missing, java.time.Instant.EPOCH, java.time.Instant.MAX), null, 0),
                new Candidate(new Snapshot(unknown, java.time.Instant.EPOCH, java.time.Instant.MAX), null, 0)), 2, 0, null, java.time.Instant.EPOCH);
        var ranking = model.rank(pool, null);
        assertThat(ranking.mode()).isEqualTo(Mode.INSUFFICIENT);
        assertThat(ranking.items()).extracting(s -> s.candidate().snapshot().film().id()).containsExactly("Q1", "Q2");
        assertThat(model.rank(new Pool(List.of(), 0, 0, null, java.time.Instant.EPOCH), null).mode()).isEqualTo(Mode.EMPTY);
    }

    @Test void typedModelMatchesPythonForAliasAndOverlappingDirectors() throws Exception {
        var artifact = fixture().path("typedModel");
        var model = read(artifact);
        var candidate = film("Q11", List.of("Q200", "Q853630", "Q12336042"), List.of("Q301", "Q301"));
        var expected = java.util.stream.StreamSupport.stream(artifact.path("candidateComparison").path("ridge").spliterator(), false)
                .filter(item -> item.path("externalId").asText().equals("Q11")).findFirst().orElseThrow();
        assertThat(model.score(candidate)).isCloseTo(expected.path("score").asDouble(), within(1e-9));
        assertThat(model.contributions(candidate)).extracting(ModelContribution::block).containsExactly("gênero", "tipo", "direção");
        var only = film("Q12", List.of(), List.of("Q300"));
        assertThat(model.score(only)).isEqualTo(model.intercept());
        assertThat(model.contributions(only)).isEmpty();
        for (var ids : List.of(List.of("Q300", "Q301"), List.of("Q300"), List.of("Q301"))) {
            var main = model.score(film("Q12", List.of("Q200"), List.of())) - model.intercept();
            var change = model.score(film("Q12", List.of("Q200"), ids)) - model.intercept() - main;
            assertThat(Math.abs(change)).isLessThanOrEqualTo(Math.min(.25, Math.abs(main) / 19) + 1e-12);
        }
    }

    @Test void rejectsTamperedBytesDuplicateKeysTrailingJsonEmptyAndOversizedFiles() throws Exception {
        byte[] raw = raw(artifact());
        assertThatThrownBy(() -> RidgeModel.read(raw, "0".repeat(64))).isInstanceOf(HistoryProblem.class);
        for (byte[] invalid : List.of(new byte[0], new byte[RidgeModel.MAX_BYTES + 1],
                "{\"active\":false,\"active\":true}".getBytes(StandardCharsets.UTF_8),
                (new String(raw, StandardCharsets.UTF_8) + " {}").getBytes(StandardCharsets.UTF_8))) {
            assertThatThrownBy(() -> RidgeModel.read(invalid, RidgeModel.sha256(invalid)))
                    .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(422));
        }
        assertThatThrownBy(() -> RidgeModel.read(null, null)).isInstanceOf(HistoryProblem.class);
    }

    @Test void rejectsIncompatibleSchemasPermissionsDimensionsCoercionsAndMetrics() throws Exception {
        List<Consumer<ObjectNode>> mutations = List.of(
                n -> n.put("format", "recommender-model/v1"),
                n -> n.put("format", "recommender-model/v2"),
                n -> n.put("format", "recommender-model/v3"),
                n -> n.put("format", "recommender-model/v4"),
                n -> ((ObjectNode) n.path("features").path("policy").path("weights")).put("director", .4),
                n -> ((tools.jackson.databind.node.ArrayNode) n.path("parameters").path("coefficients")).set(0, (JsonNode) JSON.valueToTree(-.26)),
                n -> n.put("format", "pickle"), n -> n.put("strategy", "other"), n -> n.put("active", true),
                n -> n.put("active", "false"), n -> n.put("dataKind", "unknown"), n -> n.put("modelVersion", "<script>"),
                n -> n.put("unknown", true), n -> n.remove("metrics"), n -> n.put("snapshotSha256", "bad"),
                n -> ((ObjectNode) n.path("permission")).put("provider", "TMDB"),
                n -> ((ObjectNode) n.path("permission")).put("license", "prohibited"),
                n -> ((ObjectNode) n.path("features")).put("version", "other"),
                n -> ((ObjectNode) n.path("features")).put("normalization", "all IDs"),
                n -> ((ObjectNode) n.path("features")).put("fitPartition", "test"),
                n -> ((ObjectNode) n.path("features")).putArray("vocabulary").add("genre:Q1").add("genre:Q1"),
                n -> ((ObjectNode) n.path("parameters")).putArray("coefficients"),
                n -> ((ObjectNode) n.path("parameters")).put("intercept", "1"),
                n -> ((ObjectNode) n.path("parameters")).put("intercept", Double.POSITIVE_INFINITY),
                n -> ((ObjectNode) n.path("parameters")).put("alpha", -1),
                n -> ((ObjectNode) n.path("parameters")).put("fitIntercept", false),
                n -> ((ObjectNode) n.path("split")).set("test", n.path("split").path("train")),
                n -> ((ObjectNode) n.path("metrics").path("test")).put("ridgeMae", -1),
                n -> ((ObjectNode) n.path("metrics").path("test")).put("count", 999));
        for (var mutation : mutations) {
            var model = artifact(); mutation.accept(model);
            assertThatThrownBy(() -> read(model)).isInstanceOf(HistoryProblem.class);
        }
    }

    @Test void matchingRequiresCurrentSnapshotSplitPermissionAndTrainingOnlyVocabulary() throws Exception {
        var data = JSON.treeToValue(JSON.readTree(Files.readString(Path.of("training/fixtures/experiment.json"))).path("dataset"), TrainingDataset.Dataset.class);
        assertThat(read(artifact()).matches(data)).isTrue();
        var model = artifact(); model.put("snapshotSha256", "0".repeat(64));
        assertThat(read(model).matches(data)).isFalse();
        model = artifact(); ((ObjectNode) model.path("permission")).put("personalUse", "another purpose");
        assertThat(read(model).matches(data)).isFalse();
        model = artifact(); ((tools.jackson.databind.node.ArrayNode) model.path("features").path("vocabulary")).add("genre:Q999999");
        ((tools.jackson.databind.node.ArrayNode) model.path("parameters").path("coefficients")).add(1.0);
        assertThat(read(model).matches(data)).isFalse();
    }
}

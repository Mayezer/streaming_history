package com.mayezer.streaminghistory.recommendations;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelServiceTest {
    final GenrePreferenceService preferences = mock(GenrePreferenceService.class);
    { when(preferences.profile()).thenReturn(GenreProfile.INITIAL); }

    final ModelRepository repository = mock(ModelRepository.class);
    final TrainingService training = mock(TrainingService.class);
    final ModelService service = new ModelService(repository, training, preferences);
    final Pool pool = new Pool(List.of(), 0, 0, null, Instant.EPOCH);

    TrainingDataset.Dataset data() throws Exception {
        return RidgeModelTest.JSON.treeToValue(RidgeModelTest.JSON.readTree(Files.readString(Path.of("training/fixtures/experiment.json")))
                .path("dataset"), TrainingDataset.Dataset.class);
    }
    byte[] personal() throws Exception { var model = RidgeModelTest.artifact(); model.put("dataKind", "personal"); return RidgeModelTest.raw(model); }

    @Test void missingModelKeepsBaselineWithoutReadingTrainingData() {
        when(repository.active()).thenReturn(Optional.empty());
        var result = service.rank(pool, List.of());
        assertThat(result.strategy()).isEqualTo("content-v3");
        assertThat(result.modelStatus().state()).isEqualTo("ABSENT");
        verifyNoInteractions(training);
    }

    @Test void onlyExplicitReviewOfCurrentPersonalArtifactCanActivate() throws Exception {
        var raw = personal(); var hash = RidgeModel.sha256(raw);
        when(training.snapshot()).thenReturn(data());
        assertThatThrownBy(() -> service.activate(raw, hash, false)).isInstanceOf(HistoryProblem.class);
        var fixture = RidgeModelTest.raw(RidgeModelTest.artifact());
        assertThatThrownBy(() -> service.activate(fixture, RidgeModel.sha256(fixture), true)).isInstanceOf(HistoryProblem.class);
        verifyNoInteractions(repository);
        service.activate(raw, hash, true);
        verify(repository).activate(raw, hash);
    }

    @Test void staleAndInvalidReplacementNeverReachTheWrite() throws Exception {
        byte[] raw = personal();
        when(training.snapshot()).thenReturn(TrainingDataset.prepare(new TrainingDataset.Inputs(List.of(), List.of(), List.of(), 0), Instant.EPOCH));
        assertThatThrownBy(() -> service.activate(raw, RidgeModel.sha256(raw), true))
                .isInstanceOfSatisfying(HistoryProblem.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> service.activate(raw, "0".repeat(64), true)).isInstanceOf(HistoryProblem.class);
        verifyNoInteractions(repository);
    }

    @Test void currentModelBecomesStaleOnTheNextReadAndInvalidOrFixtureModelsFallBack() throws Exception {
        byte[] raw = personal();
        when(repository.active()).thenReturn(Optional.of(new ModelRepository.Stored(raw, RidgeModel.sha256(raw), Instant.EPOCH)));
        when(training.snapshot()).thenReturn(data());
        assertThat(service.rank(pool, List.of()).strategy()).startsWith("ridge-v5-");
        assertThat(service.status().state()).isEqualTo("ACTIVE");
        when(training.snapshot()).thenReturn(TrainingDataset.prepare(new TrainingDataset.Inputs(List.of(), List.of(), List.of(), 0), Instant.EPOCH));
        assertThat(service.rank(pool, List.of()).strategy()).isEqualTo("content-v3");
        assertThat(service.status().state()).isEqualTo("STALE");
        when(repository.active()).thenReturn(Optional.of(new ModelRepository.Stored(raw, "0".repeat(64), Instant.EPOCH)));
        assertThat(service.rank(pool, List.of()).modelStatus().state()).isEqualTo("INVALID");
        byte[] fixture = RidgeModelTest.raw(RidgeModelTest.artifact());
        when(repository.active()).thenReturn(Optional.of(new ModelRepository.Stored(fixture, RidgeModel.sha256(fixture), Instant.EPOCH)));
        assertThat(service.rank(pool, List.of()).modelStatus().state()).isEqualTo("INVALID");
        verify(repository, never()).activate(any(), any());
    }

    @Test void automaticConsentNeverRetainsAnIncompatibleStrategy() throws Exception {
        var previous = AutomaticModelTest.artifact();
        previous.put("dataKind", "personal").put("format", "recommender-model/v2")
                .put("strategy", "ridge-v2").put("modelVersion", "ridge-v2-0123456789abcdef");
        var raw = RidgeModelTest.raw(previous);
        when(repository.automaticEnabled()).thenReturn(true);
        when(repository.active()).thenReturn(Optional.of(new ModelRepository.Stored(raw, RidgeModel.sha256(raw), Instant.EPOCH)));
        var result = service.rank(pool, List.of());
        assertThat(result.modelStatus().state()).isEqualTo("INVALID");
        assertThat(result.strategy()).isEqualTo("content-v3");
        verifyNoInteractions(training);
    }
    @Test void editedPreferencesImmediatelyReplaceAnAutomaticModelWithTheCurrentFallback() throws Exception {
        var previous = AutomaticModelTest.artifact(); previous.put("dataKind", "personal");
        var raw = RidgeModelTest.raw(previous);
        when(repository.automaticEnabled()).thenReturn(true);
        when(repository.active()).thenReturn(Optional.of(new ModelRepository.Stored(raw, RidgeModel.sha256(raw), Instant.EPOCH)));
        var data = data(); var inputs = data.inputs();
        when(training.snapshot()).thenReturn(TrainingDataset.prepare(new TrainingDataset.Inputs(inputs.personal(),
                inputs.catalog(), inputs.poolIds(), inputs.unresolvedImports(), inputs.omissions(), GenreProfile.EMPTY), data.generatedAt()));
        when(preferences.profile()).thenReturn(GenreProfile.EMPTY);
        var result = service.rank(pool, List.of());
        assertThat(result.strategy()).isEqualTo("content-v3");
        assertThat(result.modelStatus().state()).isEqualTo("STALE");
        assertThat(result.modelStatus().message()).contains("preferências", "aprendizado automático");
        assertThat(service.automaticStatus().enabled()).isTrue();
        verify(repository, never()).activate(any(), any());
        verify(repository, never()).automaticEnabled(false);
    }

    @Test void unsafeFiniteParametersCannotActivateOrServeInvalidScores() throws Exception {
        var node = RidgeModelTest.artifact(); node.put("dataKind", "personal");
        var parameters = (tools.jackson.databind.node.ObjectNode) node.path("parameters");
        parameters.put("intercept", Double.MAX_VALUE);
        parameters.putArray("coefficients");
        var weights = (tools.jackson.databind.node.ArrayNode) parameters.path("coefficients");
        for (int i = 0; i < node.path("features").path("vocabulary").size(); i++) weights.add(Double.MAX_VALUE);
        var raw = RidgeModelTest.raw(node);
        assertThatThrownBy(() -> service.activate(raw, RidgeModel.sha256(raw), true)).isInstanceOf(HistoryProblem.class);
        verify(repository, never()).activate(any(), any());
        when(repository.active()).thenReturn(Optional.of(new ModelRepository.Stored(raw, RidgeModel.sha256(raw), Instant.EPOCH)));
        when(training.snapshot()).thenReturn(data());
        var metadata = data().inputs().catalog().getFirst();
        var candidate = new Candidate(new com.mayezer.streaminghistory.catalog.CatalogData.Snapshot(
                RidgeModelTest.film(metadata.externalId(), metadata.genres(), metadata.directors()), Instant.EPOCH, Instant.MAX), null, 0);
        assertThat(service.rank(new Pool(List.of(candidate), 1, 0, null, Instant.EPOCH), List.of()).modelStatus().state()).isEqualTo("INVALID");
    }
}

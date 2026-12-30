package com.mayezer.streaminghistory.recommendations;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import com.mayezer.streaminghistory.catalog.CatalogData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AutomaticModelTest {
    final GenrePreferenceService preferences = mock(GenrePreferenceService.class);
    { when(preferences.profile()).thenReturn(GenreProfile.INITIAL); }

    static ObjectNode artifact() throws Exception {
        return (ObjectNode) RidgeModelTest.JSON.readTree(Files.readString(Path.of("build/model-parity.json"))).path("automaticModel");
    }
    static TrainingDataset.Dataset data() throws Exception {
        return RidgeModelTest.JSON.treeToValue(RidgeModelTest.JSON.readTree(Files.readString(Path.of("training/fixtures/experiment.json")))
                .path("dataset"), TrainingDataset.Dataset.class);
    }

    @Test void servingModelMatchesActualPythonPredictionsAndUsesAllUsableRatings() throws Exception {
        var raw = RidgeModelTest.raw(artifact());
        var model = RidgeModel.read(raw, RidgeModel.sha256(raw));
        assertThat(model.automatic()).isTrue();
        assertThat(model.matches(data())).isTrue();
        assertThat(model.count("train")).isEqualTo(10);
        var cases = RidgeModelTest.JSON.readTree(Files.readString(Path.of("build/model-parity.json"))).path("automaticCases");
        for (var item : cases) {
            var genres = new java.util.ArrayList<Named>();
            var directors = new java.util.ArrayList<Named>();
            for (var id : item.path("genres")) genres.add(new Named(id.asText(), id.asText()));
            for (var id : item.path("directors")) directors.add(new Named(id.asText(), id.asText()));
            var film = new Film("Q999", "Fictício", null, null, null, null, genres, directors, 1);
            assertThat(model.score(film)).isCloseTo(item.path("expected").asDouble(), within(1e-9));
        }
    }

    @Test void automaticActivationRequiresPersistentAuthorizationAndAnUnchangedSnapshot() throws Exception {
        var repository = mock(ModelRepository.class);
        var training = mock(TrainingService.class);
        var service = new ModelService(repository, training, preferences);
        var document = artifact(); document.put("dataKind", "personal");
        var raw = RidgeModelTest.raw(document); var checksum = RidgeModel.sha256(raw);
        assertThatThrownBy(() -> service.activateAutomatically(raw, checksum)).isInstanceOf(com.mayezer.streaminghistory.history.HistoryProblem.class);
        when(repository.lockAutomaticEnabled()).thenReturn(true);
        when(training.snapshot()).thenReturn(data());
        service.activateAutomatically(raw, checksum);
        verify(repository).activate(raw, checksum);
        verify(repository, never()).automaticEnabled(true);
        document.put("snapshotSha256", "0".repeat(64));
        var stale = RidgeModelTest.raw(document);
        assertThatThrownBy(() -> service.activateAutomatically(stale, RidgeModel.sha256(stale)))
                .isInstanceOf(com.mayezer.streaminghistory.history.HistoryProblem.class);
        verify(repository, times(1)).activate(any(), any());
        service.deactivate();
        verify(repository).automaticEnabled(false);
        verify(repository).deactivate();
    }

    @Test void automaticServingRejectsMissingTrainingMembersAndNonFiniteParameters() throws Exception {
        var node = artifact();
        ((tools.jackson.databind.node.ArrayNode) node.path("split").path("train")).remove(0);
        var raw = RidgeModelTest.raw(node);
        assertThat(RidgeModel.read(raw, RidgeModel.sha256(raw)).matches(data())).isFalse();
        node = artifact(); ((ObjectNode) node.path("parameters")).put("alpha", 10);
        raw = RidgeModelTest.raw(node);
        byte[] invalid = raw;
        assertThatThrownBy(() -> RidgeModel.read(invalid, RidgeModel.sha256(invalid))).isInstanceOf(com.mayezer.streaminghistory.history.HistoryProblem.class);
    }
}

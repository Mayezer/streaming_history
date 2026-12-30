package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.recommendations.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FrontendControlController.class)
@Import(SecurityConfiguration.class)
class FrontendControlWebTest {
    static final String BASE = "/api/frontend/recommendations/", TYPE = "application/x-www-form-urlencoded";
    @Autowired MockMvc mvc;
    @MockitoBean FrontendControlService forms;
    @MockitoBean ModelService models;
    @MockitoBean TrainingService training;
    @MockitoBean GenrePreferenceService preferences;
    final MockMultipartFile artifact = new MockMultipartFile("artifact", "../../private.json", "application/json", "{}".getBytes());
    final MockMultipartFile checksum = new MockMultipartFile("checksum", "model.json.sha256", "text/plain", ("a".repeat(64) + "  model.json\n").getBytes());

    @Test void readsExposeOnlyScreenContractAndSessionCsrfWithoutTrainingOrActivation() throws Exception {
        when(forms.model(any())).thenAnswer(c -> new FrontendControls.ModelForm(
                new FrontendControls.Model("ABSENT", "Nenhum modelo ativado.", null, null, 0, null, null, false),
                new FrontendControls.Learning(false, "DISABLED", "Desativado.", null, null), new GenrePreferenceService.State(GenreProfile.INITIAL, 0, List.of()), Instant.EPOCH, c.getArgument(0)));
        mvc.perform(get(BASE + "model")).andExpect(status().isOk()).andExpect(jsonPath("$.csrf.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.csrf.token").isString()).andExpect(jsonPath("$.model.inUse").value(false))
                .andExpect(jsonPath("$.inputs").doesNotExist()).andExpect(jsonPath("$.artifact").doesNotExist())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))));
        mvc.perform(get(BASE + "training")).andExpect(status().isOk());
        mvc.perform(get(BASE + "comparison")).andExpect(status().isOk());
        verifyNoInteractions(models, training);
    }
    @Test void everyMutationAndDatasetDownloadRequiresCsrfAndSameOrigin() throws Exception {
        for (String path : List.of("model/preferences", "model/automatic", "model/deactivate", "training/snapshot")) {
            mvc.perform(post(BASE + path).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(BASE + path).contentType(TYPE).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        }
        mvc.perform(multipart(BASE + "model/activate").file(artifact).file(checksum)).andExpect(status().isForbidden());
        verifyNoInteractions(models, training);
    }
    @Test void explicitConsentAndDeactivationCannotBeInferred() throws Exception {
        for (String path : List.of("automatic", "deactivate"))
            mvc.perform(post(BASE + "model/" + path).contentType(TYPE).with(csrf())).andExpect(status().isUnprocessableContent());
        verifyNoInteractions(models);
        mvc.perform(post(BASE + "model/automatic").contentType(TYPE).with(csrf()).param("confirmed", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(true));
        verify(models).enableAutomatic();
        mvc.perform(post(BASE + "model/deactivate").contentType(TYPE).with(csrf()).param("confirmed", "true")).andExpect(status().isOk());
        verify(models).deactivate();
    }
    @Test void preferenceEditingPreservesRepeatedFieldsAndAnExplicitEmptySelection() throws Exception {
        mvc.perform(post(BASE + "model/preferences").contentType(TYPE).with(csrf())
                .param("genres", "Q157443", "Q471839").param("revision", "3")).andExpect(status().isOk());
        verify(preferences).save(List.of("Q157443", "Q471839"), 3L);
        mvc.perform(post(BASE + "model/preferences").contentType(TYPE).with(csrf()).param("revision", "4"))
                .andExpect(status().isOk());
        verify(preferences).save(List.of(), 4L);
        verifyNoInteractions(models, training);
    }
    @Test void multipartActivationDelegatesExactBytesChecksumAndExplicitReview() throws Exception {
        mvc.perform(multipart(BASE + "model/activate").file(artifact).file(checksum).with(csrf())).andExpect(status().isUnprocessableContent());
        verifyNoInteractions(models);
        mvc.perform(multipart(BASE + "model/activate").file(artifact).file(checksum).with(csrf()).param("reviewed", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(true));
        verify(models).activate(artifact.getBytes(), "a".repeat(64), true);
    }
    @Test void invalidMissingEmptyAndExcessiveFilesNeverReplaceTheModel() throws Exception {
        for (var bad : List.of(new MockMultipartFile("checksum", "bad".getBytes()), new MockMultipartFile("checksum", new byte[129])))
            mvc.perform(multipart(BASE + "model/activate").file(artifact).file(bad).with(csrf()).param("reviewed", "true"))
                    .andExpect(status().isUnprocessableContent());
        for (var bad : List.of(new MockMultipartFile("artifact", new byte[0]), new MockMultipartFile("artifact", new byte[10_000_001])))
            mvc.perform(multipart(BASE + "model/activate").file(bad).file(checksum).with(csrf()).param("reviewed", "true"))
                    .andExpect(status().isUnprocessableContent());
        mvc.perform(multipart(BASE + "model/activate").file(artifact).with(csrf()).param("reviewed", "true")).andExpect(status().isBadRequest());
        verifyNoInteractions(models);
    }
    @Test void staleActivationAndDatabaseFailuresReturnSafeJson() throws Exception {
        doThrow(new HistoryProblem(409, "Dados mudaram. Modelo anterior preservado.")).when(models).activate(any(), any(), anyBoolean());
        mvc.perform(multipart(BASE + "model/activate").file(artifact).file(checksum).with(csrf()).param("reviewed", "true"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Dados mudaram. Modelo anterior preservado."));
        when(forms.model(any())).thenThrow(new IllegalStateException("secret /private/path"));
        mvc.perform(get(BASE + "model")).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.reference").isString())
                .andExpect(content().string(not(containsString("secret"))));
    }
    @Test void explicitDatasetDownloadIsAnAttachmentWithFreshVersionedData() throws Exception {
        var data = new TrainingDataset.Dataset("recommender-dataset/v5", Instant.EPOCH, "a".repeat(64),
                new TrainingDataset.Inputs(List.of(), List.of(), List.of(), 0), null, null, null, null, List.of());
        when(training.snapshot()).thenReturn(data);
        mvc.perform(post(BASE + "training/snapshot").contentType(TYPE).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.format").value("recommender-dataset/v5"))
                .andExpect(header().string("Content-Disposition", containsString("recommender-dataset-" + "a".repeat(64) + ".json")))
                .andExpect(header().string("Cache-Control", "no-store"));
        verify(training).snapshot();
        mvc.perform(get(BASE + "training/snapshot")).andExpect(status().isMethodNotAllowed());
    }
    @Test void multipartParsingFailureUsesSafeJsonWithModelSpecificLimits() throws Exception {
        doThrow(new org.springframework.web.multipart.MaxUploadSizeExceededException(50_000_000)).when(models).activate(any(), any(), anyBoolean());
        mvc.perform(multipart(BASE + "model/activate").file(artifact).file(checksum).with(csrf()).param("reviewed", "true"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.message").value(containsString("128 bytes")));
    }

}

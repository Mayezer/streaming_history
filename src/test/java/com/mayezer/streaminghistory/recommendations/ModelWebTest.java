package com.mayezer.streaminghistory.recommendations;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ModelController.class)
@Import(SecurityConfiguration.class)
class ModelWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean ModelService service;

    @Test void automaticLearningRequiresProtectedExplicitAuthorizationAndShowsProgressWithoutInventingMetrics() throws Exception {
        mvc.perform(post("/recommendations/model/automatic")).andExpect(status().isForbidden());
        mvc.perform(post("/recommendations/model/automatic").with(csrf()).header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        verify(service, never()).enableAutomatic();
        mvc.perform(post("/recommendations/model/automatic").with(csrf())).andExpect(status().isSeeOther());
        verify(service).enableAutomatic();
        when(service.status()).thenReturn(new ModelStatus("ACTIVE", "Modelo atualizado.", "ridge-v2-0123456789abcdef", java.time.Instant.EPOCH,
                8.0, 10, null, null));
        when(service.automaticStatus()).thenReturn(new AutomaticStatus(true, "READY", "Atualizado automaticamente.", "ridge-v2-0123456789abcdef", java.time.Instant.EPOCH));
        mvc.perform(get("/recommendations/model")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Desativar aprendizado automático e usar baseline")))
                .andExpect(content().string(containsString("todas as notas utilizáveis")))
                .andExpect(content().string(not(containsString("MAE Ridge"))))
                .andExpect(content().string(not(containsString("Revisei os dados pessoais"))));
    }
    final MockMultipartFile artifact = new MockMultipartFile("artifact", "../../private.json", "application/json", "{}".getBytes(StandardCharsets.UTF_8));
    final MockMultipartFile checksum = new MockMultipartFile("checksum", "model.json.sha256", "text/plain", ("a".repeat(64) + "  model.json\n").getBytes(StandardCharsets.US_ASCII));

    @Test void absentModelShowsProtectedExplicitActivationAndNoPrivateInputs() throws Exception {
        when(service.status()).thenReturn(new ModelStatus("ABSENT", "Nenhum modelo ativado.", null, null, null, 0, null, null));
        mvc.perform(get("/recommendations/model")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString("Nenhum modelo ativado")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("Revisei os dados pessoais")))
                .andExpect(content().string(not(containsString("Desativar modelo e usar baseline"))));
    }

    @Test void activeModelShowsRealMetricsEscapedVersionAndDeactivation() throws Exception {
        when(service.status()).thenReturn(new ModelStatus("STALE", "Modelo desatualizado.", "<script>versão</script>", java.time.Instant.EPOCH,
                5.0, 6, new ModelMetrics(2, 2.5, 3.0), new ModelMetrics(2, 3.5, 4.0)));
        mvc.perform(get("/recommendations/model")).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;versão&lt;/script&gt;")))
                .andExpect(content().string(containsString("MAE Ridge 2.5")))
                .andExpect(content().string(containsString("Desativar modelo e usar baseline")));
    }

    @Test void mutationsRequireValidCsrfAndLocalOrigin() throws Exception {
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).file(checksum)).andExpect(status().isForbidden());
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).file(checksum).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).file(checksum).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        mvc.perform(post("/recommendations/model/deactivate")).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void explicitUploadPassesExactBytesChecksumAndReviewThenRedirects() throws Exception {
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).file(checksum).param("reviewed", "true").with(csrf()))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations/model"));
        verify(service).activate(artifact.getBytes(), "a".repeat(64), true);
        mvc.perform(post("/recommendations/model/deactivate").with(csrf()))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations/model"));
        verify(service).deactivate();
    }

    @Test void malformedManifestMissingPartAndExcessiveFilesAreLocalized() throws Exception {
        var invalid = new MockMultipartFile("checksum", "bad", "text/plain", "../../model.json".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).file(invalid).with(csrf())).andExpect(status().isUnprocessableEntity());
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).with(csrf())).andExpect(status().isBadRequest());
        var tooLarge = new MockMultipartFile("artifact", new byte[RidgeModel.MAX_BYTES + 1]);
        mvc.perform(multipart("/recommendations/model/activate").file(tooLarge).file(checksum).with(csrf())).andExpect(status().isUnprocessableEntity());
        verifyNoInteractions(service);
    }

    @Test void failedActivationIsSafeAndMissingReviewIsNeverInferred() throws Exception {
        doThrow(new HistoryProblem(409, "Modelo anterior preservado.")).when(service).activate(any(), any(), eq(false));
        mvc.perform(multipart("/recommendations/model/activate").file(artifact).file(checksum).with(csrf()))
                .andExpect(status().isConflict()).andExpect(content().string(containsString("Modelo anterior preservado")));
    }
}

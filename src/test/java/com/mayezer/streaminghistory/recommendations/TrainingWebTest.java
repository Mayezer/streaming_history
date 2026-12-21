package com.mayezer.streaminghistory.recommendations;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import static com.mayezer.streaminghistory.recommendations.TrainingDataset.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(TrainingController.class)
@Import(SecurityConfiguration.class)
class TrainingWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean TrainingService service;

    @Test void emptyCoverageExplainsInsufficiencyAndRendersExplicitProtectedDownload() throws Exception {
        when(service.snapshot()).thenReturn(TrainingDataset.prepare(new Inputs(List.of(), List.of(), List.of(), 0), TrainingDatasetTest.NOW));
        mvc.perform(get("/recommendations/training")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString("Treino pessoal bloqueado")))
                .andExpect(content().string(containsString("fora do repositório")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("/recommendations/training/snapshot")));
    }

    @Test void structurallyUsableDataStillRequiresReviewInsteadOfClaimingSufficiency() throws Exception {
        when(service.snapshot()).thenReturn(TrainingDataset.prepare(TrainingDatasetTest.fixture(10), TrainingDatasetTest.NOW));
        mvc.perform(get("/recommendations/training")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Recortes preparados para revisão")))
                .andExpect(content().string(not(containsString("Treino pessoal bloqueado"))))
                .andExpect(content().string(containsString("6 / 2 / 2")));
    }

    @Test void downloadRejectsMissingInvalidCsrfAndForeignOriginWithoutReadingPersonalData() throws Exception {
        var path = "/recommendations/training/snapshot";
        mvc.perform(post(path)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void explicitDownloadHasFixedAttachmentNameNoStoreAndVersionedJson() throws Exception {
        var data = TrainingDataset.prepare(TrainingDatasetTest.fixture(10), TrainingDatasetTest.NOW);
        when(service.snapshot()).thenReturn(data);
        mvc.perform(post("/recommendations/training/snapshot").with(csrf())).andExpect(status().isOk())
                .andExpect(content().contentType("application/json"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"recommender-dataset-" + data.snapshotSha256() + ".json\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.format").value(FORMAT))
                .andExpect(jsonPath("$.split.train.length()").value(6))
                .andExpect(jsonPath("$.inputs.personal[0].scoreTenths").value(10));
        mvc.perform(get("/recommendations/training/snapshot")).andExpect(status().isMethodNotAllowed());
    }

    @Test void databaseFailureIsLocalizedAndDoesNotExposeInternalData() throws Exception {
        when(service.snapshot()).thenThrow(new DataAccessResourceFailureException("SECRET_DATABASE_PATH"));
        mvc.perform(get("/recommendations/training")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(containsString("Não foi possível acessar o banco")))
                .andExpect(content().string(not(containsString("SECRET_DATABASE_PATH"))));
    }
}

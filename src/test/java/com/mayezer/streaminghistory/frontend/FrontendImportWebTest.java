package com.mayezer.streaminghistory.frontend;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.imports.*;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FrontendImportController.class)
@Import(SecurityConfiguration.class)
class FrontendImportWebTest {
    static final String BASE = "/api/frontend/imports", TYPE = "application/x-www-form-urlencoded";
    static final UUID BATCH = UUID.randomUUID(), ITEM = UUID.randomUUID();
    @Autowired MockMvc mvc;
    @MockitoBean FrontendImportService forms;
    @MockitoBean ImportService imports;
    @MockitoBean ImportWorker worker;
    @MockitoBean ReconciliationService reconciliation;
    @BeforeEach void clearStartupRecovery() { clearInvocations(worker); }

    @Test void readsHavePrivateHeadersSessionCsrfAndNoActions() throws Exception {
        when(forms.index(eq(0), any())).thenAnswer(call -> new FrontendImports.Index(
                new FrontendImports.Page<>(List.of(), 0, 0, false), List.of("pessoal"), NetflixCsvParser.FORMAT,
                NetflixCsvParser.MAX_BYTES, NetflixCsvParser.MAX_RECORDS, call.getArgument(1)));
        mvc.perform(get(BASE)).andExpect(status().isOk()).andExpect(jsonPath("$.csrf.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.csrf.token").isString()).andExpect(jsonPath("$.maxBytes").value(10485760))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))))
                .andExpect(header().string("X-Frame-Options", "DENY"));
        mvc.perform(get(BASE + "/" + BATCH)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + BATCH + "/items/" + ITEM)).andExpect(status().isOk());
        verifyNoInteractions(imports, worker, reconciliation);
    }
    @Test void uploadProcessAndDecisionRequireCsrfAndLocalOrigin() throws Exception {
        mvc.perform(multipart(BASE).file(new MockMultipartFile("file", new byte[0]))).andExpect(status().isForbidden());
        for (String path : List.of(BASE + "/" + BATCH + "/process", BASE + "/" + BATCH + "/items/" + ITEM)) {
            mvc.perform(post(path).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf().useInvalidToken()).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com").contentType(TYPE)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(forms, imports, worker, reconciliation);
    }
    @Test void multipartDelegatesExactProfileAndFormatWithoutProcessing() throws Exception {
        when(imports.upload(eq("NETFLIX"), eq(NetflixCsvParser.FORMAT), eq("pessoal"), eq(true), any())).thenReturn(BATCH);
        mvc.perform(multipart(BASE).file(new MockMultipartFile("file", "Title,Date\nFicticio,1/2/26".getBytes()))
                .param("source", "NETFLIX").param("format", NetflixCsvParser.FORMAT).param("scope", "pessoal")
                .param("confirmNewScope", "true").with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batchId").value(BATCH.toString()));
        verifyNoInteractions(worker, reconciliation);
    }
    @Test void processAcknowledgesRequestWithoutClaimingCompletion() throws Exception {
        mvc.perform(post(BASE + "/" + BATCH + "/process").with(csrf()).contentType(TYPE))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.accepted").value(true));
        verify(worker).start(BATCH); verifyNoInteractions(reconciliation);
    }
    @Test void decisionsBindAllRevisionsExactlyAndDelegateExistingAction() throws Exception {
        mvc.perform(post(BASE + "/" + BATCH + "/items/" + ITEM).with(csrf()).contentType(TYPE)
                .param("version", "9007199254740993").param("action", "FORGET").param("receiptVersion", "9007199254740995")
                .param("targetVersion", "9007199254740997").param("confirmed", "true").param("reason", "Motivo fictício").param("orphan", "KEEP"))
                .andExpect(status().isOk());
        verify(reconciliation).decide(eq(BATCH), eq(ITEM), argThat(d -> d.version() == 9007199254740993L
                && d.receiptVersion() == 9007199254740995L && d.targetVersion() == 9007199254740997L
                && d.action() == ImportData.Action.FORGET && Boolean.TRUE.equals(d.confirmed()) && "KEEP".equals(d.orphan())));
    }
    @Test void malformedDecisionsNeverReachServiceAndMissingFileHasJsonError() throws Exception {
        for (String field : List.of("version", "targetVersion", "receiptVersion", "eventVersion", "movieId", "date", "action")) {
            var request = post(BASE + "/" + BATCH + "/items/" + ITEM).with(csrf()).contentType(TYPE);
            if (!"version".equals(field)) request.param("version", "0");
            mvc.perform(request.param(field, "invalid"))
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.reference").isString());
        }
        mvc.perform(multipart(BASE).with(csrf()).param("source", "NETFLIX").param("format", NetflixCsvParser.FORMAT).param("scope", "pessoal"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        verifyNoInteractions(reconciliation, imports);
    }
    @Test void multipartInfrastructureFailuresHaveSafeJsonBeforeAnyStaging() throws Exception {
        when(imports.upload(any(), any(), any(), anyBoolean(), any()))
                .thenThrow(new org.springframework.web.multipart.MaxUploadSizeExceededException(50_000_000));
        mvc.perform(multipart(BASE).file(new MockMultipartFile("file", new byte[0])).with(csrf())
                .param("source", "NETFLIX").param("format", NetflixCsvParser.FORMAT).param("scope", "ficticio"))
                .andExpect(status().isContentTooLarge()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.message").value("O envio excede o limite. Use CSV de até 10 MiB."))
                .andExpect(jsonPath("$.reference").isString());
        verifyNoInteractions(worker, reconciliation);
    }
    @Test void safeFailuresRetainStatusesWithoutExposingDatabaseDetails() throws Exception {
        when(forms.index(eq(-1), any())).thenThrow(new HistoryProblem(400, "Página inválida."));
        when(forms.index(eq(0), any())).thenThrow(new DataAccessResourceFailureException("password /private/file SELECT secret"));
        mvc.perform(get(BASE).param("page", "-1")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Página inválida."));
        mvc.perform(get(BASE)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reference").isString())
                .andExpect(content().string(not(containsString("secret"))));
        mvc.perform(get(BASE + "/invalid")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        doThrow(new HistoryProblem(409, "Outro lote está em processamento.")).when(worker).start(BATCH);
        mvc.perform(post(BASE + "/" + BATCH + "/process").with(csrf()).contentType(TYPE)).andExpect(status().isConflict());
    }
}

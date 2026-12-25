package com.mayezer.streaminghistory.frontend;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({FrontendController.class, FrontendApiController.class})
@Import(SecurityConfiguration.class)
class FrontendWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean FrontendService service;

    @Test void exposesOnlyTheExplicitReadContractWithPrivateHeaders() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.overview()).thenReturn(new FrontendOverview(new FrontendOverview.Metrics(1, 2, 1, "0,00", 1),
                List.of(new FrontendOverview.RecentMovie(id, "<script>Fictício</script>", null, 2,
                        LocalDate.of(2026, 12, 24), "Deslike")), Instant.EPOCH));
        mvc.perform(get("/api/frontend/overview"))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.summary.films").value(1))
                .andExpect(jsonPath("$.summary.averageLabel").value("0,00"))
                .andExpect(jsonPath("$.recent[0].id").value(id.toString()))
                .andExpect(jsonPath("$.recent[0].year").isEmpty())
                .andExpect(jsonPath("$.recent[0].lastDate").value("2026-12-24"))
                .andExpect(jsonPath("$.recent[0].ratingLabel").value("Deslike"))
                .andExpect(jsonPath("$.recent[0].version").doesNotExist())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))))
                .andExpect(header().string("X-Frame-Options", "DENY"));
    }

    @Test void databaseAndUnexpectedFailuresDoNotExposeDetailsOrHtml() throws Exception {
        when(service.overview()).thenThrow(new DataAccessResourceFailureException("PRIVATE_DB_PASSWORD_AND_PATH"));
        mvc.perform(get("/api/frontend/overview")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(containsString("Não foi possível acessar o banco")))
                .andExpect(jsonPath("$.reference").isString())
                .andExpect(content().string(not(containsString("PRIVATE_DB_PASSWORD_AND_PATH"))));
        doThrow(new IllegalStateException("PRIVATE_STACK_TRACE")).when(service).overview();
        mvc.perform(get("/api/frontend/overview")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(containsString("Não foi possível carregar o resumo")))
                .andExpect(content().string(not(containsString("PRIVATE_STACK_TRACE"))));
    }

    @Test void shellForwardsOnlyApplicationPathsAndNeverFakesMissingAssets() throws Exception {
        for (String path : List.of("/app", "/app/", "/app/future/deep-link"))
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/ui/index.html"));
        mvc.perform(get("/ui/missing.js")).andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }

    @Test void keepsSameOriginCsrfAndReadOnlyMethods() throws Exception {
        mvc.perform(get("/api/frontend/overview").header("Origin", "https://example.com")).andExpect(status().isForbidden());
        mvc.perform(get("/api/frontend/overview").with(request -> { request.setServerName("example.com"); return request; })).andExpect(status().isForbidden());
        mvc.perform(post("/api/frontend/overview")).andExpect(status().isForbidden());
        mvc.perform(post("/api/frontend/overview").with(csrf())).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(service);
    }
}

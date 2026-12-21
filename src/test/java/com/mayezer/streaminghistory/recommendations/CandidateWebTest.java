package com.mayezer.streaminghistory.recommendations;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.catalog.CatalogData.Film;
import com.mayezer.streaminghistory.catalog.CatalogData.Snapshot;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CandidateController.class)
@Import(SecurityConfiguration.class)
class CandidateWebTest {
    static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    @Autowired MockMvc mvc;
    @MockitoBean CandidateService service;

    @BeforeEach void setup() {
        when(service.enabled()).thenReturn(true);
        when(service.pool()).thenReturn(new Pool(List.of(), 0, 0, null, NOW));
    }

    @Test void firstReadIsHonestAboutColdStartWithoutFetchingAnything() throws Exception {
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Nenhuma atualização realizada")))
                .andExpect(content().string(containsString("não personalizada")))
                .andExpect(content().string(containsString("Não há candidatos elegíveis")))
                .andExpect(content().string(containsString("CC0")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
        verify(service, never()).refresh();
    }

    @Test void rendersSourceDatesStaleFailureAndUnresolvedWarningsAndEscapesMetadata() throws Exception {
        var film = new Film("Q900001", "<script>título</script>", null, null, null, "<script>descrição</script>", List.of(), List.of(), 1);
        var old = NOW.minusSeconds(172800);
        when(service.pool()).thenReturn(new Pool(List.of(new Candidate(new Snapshot(film, old, old.plusSeconds(86400)), UUID.randomUUID())),
                1, 2, new Refresh(NOW, old, "SOURCE_UNAVAILABLE"), NOW));
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Fonte indisponível")))
                .andExpect(content().string(containsString("Conjunto desatualizado")))
                .andExpect(content().string(containsString("Cache desatualizado")))
                .andExpect(content().string(containsString("2 itens de importação")))
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("Abrir filme local")));
    }

    @Test void refreshUsesCsrfOriginProtectionAndPostRedirectGet() throws Exception {
        mvc.perform(post("/recommendations/refresh")).andExpect(status().isForbidden());
        mvc.perform(post("/recommendations/refresh").with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(post("/recommendations/refresh").with(csrf()).header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        verify(service, never()).refresh();
        mvc.perform(post("/recommendations/refresh").with(csrf())).andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/recommendations"));
        verify(service).refresh();
    }

    @Test void displaysDisabledAndRunningStatesAndLocalizedCooldown() throws Exception {
        when(service.enabled()).thenReturn(false);
        when(service.running()).thenReturn(true);
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("catálogo externo está desativado")))
                .andExpect(content().string(containsString("Atualização em andamento")))
                .andExpect(content().string(containsString("disabled=\"disabled\"")));
        doThrow(new HistoryProblem(429, "Aguarde um minuto entre tentativas.")).when(service).refresh();
        mvc.perform(post("/recommendations/refresh").with(csrf())).andExpect(status().isTooManyRequests())
                .andExpect(content().string(containsString("Aguarde um minuto")));
    }
}

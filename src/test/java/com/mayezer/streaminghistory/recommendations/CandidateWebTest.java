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
import com.mayezer.streaminghistory.catalog.CatalogData.Named;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryData.Page;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.availability.AvailabilityData.*;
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
    @MockitoBean AvailabilityService availability;

    @BeforeEach void setup() {
        when(service.enabled()).thenReturn(true);
        when(availability.cached(anyList())).thenAnswer(call -> {
            java.util.Map<String, View> views = new java.util.HashMap<>();
            List<String> ids = call.getArgument(0);
            for (String id : ids) views.put(id, new View(null, null, true, false));
            return views;
        });
        setPool(new Pool(List.of(), 0, 0, null, NOW));
    }

    void setPool(Pool pool) { when(service.recommendations()).thenReturn(ContentRanking.rank(pool, List.of())); }

    @Test void availabilityRequiresCsrfAndOriginAndReturnsAnEscapedFragmentOrFullPage() throws Exception {
        var offers = List.of(new Offer("<script>Serviço</script>", Modality.ADDON, "Canal adicional", "https://example.com/film", null));
        var view = new View(new Entry(new Result("tt1234567", offers), NOW, NOW.plusSeconds(86400), NOW, null), null, true, true);
        when(availability.lookup("Q900001")).thenReturn(view);
        when(availability.local("Q900001")).thenReturn(view);
        String path = "/recommendations/Q900001/availability";
        mvc.perform(post(path)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        verify(availability, never()).lookup(anyString());
        mvc.perform(post(path).with(csrf()).header("X-Availability-Fragment", "true"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("&lt;script&gt;Serviço")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(not(containsString("<main>"))))
                .andExpect(content().string(containsString("Assinatura adicional")))
                .andExpect(content().string(containsString("Disponibilidade desatualizada")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("Consulta (UTC)")));
        mvc.perform(post(path).with(csrf())).andExpect(status().isOk()).andExpect(content().string(containsString("Voltar às recomendações")));
        mvc.perform(get(path)).andExpect(status().isOk());
        verify(availability, times(2)).lookup("Q900001");
        verify(availability).local("Q900001");
    }

    @Test void unavailableAndUnidentifiedAvailabilityDoNotClaimUniversalAbsence() throws Exception {
        String path = "/recommendations/Q900001/availability";
        when(availability.local("Q900001")).thenReturn(new View(new Entry(new Result(null, List.of()), NOW, NOW.plusSeconds(86400), NOW, null), null, false, false));
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string(containsString("Identidade IMDb ausente ou ambígua")))
                .andExpect(content().string(containsString("sem chave configurada")));
        when(availability.local("Q900001")).thenReturn(new View(new Entry(new Result("tt1234567", List.of()), NOW, NOW.plusSeconds(86400), NOW, null), null, true, false));
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string(containsString("Não há informação de oferta BR nesta fonte")));
    }

    @Test void feedbackPageEscapesTitlesAndRendersVersionedUndoAndPagination() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.feedback(0)).thenReturn(new Page<>(List.of(new Feedback(id, "<script>título</script>", 2026, 7, NOW)), 0, 26));
        mvc.perform(get("/recommendations/feedback")).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;título")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("/movies/" + id + "/feedback/delete")))
                .andExpect(content().string(containsString("name=\"version\" value=\"7\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("page=1")))
                .andExpect(content().string(containsString("Ano: 2026")));
    }

    @Test void feedbackPostsRequireCsrfAndSameOriginAndRedirectAfterSuccess() throws Exception {
        UUID id = UUID.randomUUID();
        for (String path : List.of("/recommendations/Q900001/feedback", "/movies/" + id + "/feedback/delete")) {
            mvc.perform(post(path).param("version", "0")).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf().useInvalidToken()).param("version", "0")).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com").param("version", "0"))
                    .andExpect(status().isForbidden());
        }
        verify(service, never()).dismiss(any(), any());
        verify(service, never()).undoFeedback(any(), any());
        mvc.perform(post("/recommendations/Q900001/feedback").with(csrf()).param("version", "0"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations"));
        mvc.perform(post("/movies/" + id + "/feedback/delete").with(csrf()).param("version", "1"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations/feedback"));
        verify(service).dismiss("Q900001", 0L);
        verify(service).undoFeedback(id, 1L);
    }

    @Test void feedbackErrorsAreLocalizedAndMalformedVersionsAreRejected() throws Exception {
        doThrow(new HistoryProblem(409, "O filme ou o desinteresse foi alterado.")).when(service).dismiss("Q900001", 0L);
        mvc.perform(post("/recommendations/Q900001/feedback").with(csrf()).param("version", "0"))
                .andExpect(status().isConflict()).andExpect(content().string(containsString("desinteresse foi alterado")));
        mvc.perform(post("/recommendations/Q900001/feedback").with(csrf()).param("version", "oops"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/movies/invalid/feedback/delete").with(csrf()).param("version", "0"))
                .andExpect(status().isBadRequest());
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
        setPool(new Pool(List.of(new Candidate(new Snapshot(film, old, old.plusSeconds(86400)), UUID.randomUUID(), 0)),
                1, 2, new Refresh(NOW, old, "SOURCE_UNAVAILABLE"), NOW));
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Fonte indisponível")))
                .andExpect(content().string(containsString("Conjunto desatualizado")))
                .andExpect(content().string(containsString("Cache desatualizado")))
                .andExpect(content().string(containsString("2 itens de importação")))
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("Abrir filme local")))
                .andExpect(content().string(containsString("/recommendations/Q900001/feedback")))
                .andExpect(content().string(containsString("Sem interesse")));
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

    @Test void rendersRealReasonsAndScoresAndEscapesPersonalEvidence() throws Exception {
        var genre = new Named("Q900010", "<script>gênero</script>");
        var film = new Film("Q900001", "Candidato fictício", null, null, null, null, List.of(genre), List.of(), 1);
        var source = new Film("Q900002", "<script>origem</script>", null, null, null, null, List.of(genre), List.of(), 1);
        var pool = new Pool(List.of(new Candidate(new Snapshot(film, NOW, NOW.plusSeconds(86400)), null, 0)), 1, 0, null, NOW);
        var evidence = new Evidence(UUID.randomUUID(), source, 95, List.of(java.time.LocalDate.of(2026, 12, 21)));
        when(service.recommendations()).thenReturn(ContentRanking.rank(pool, List.of(evidence)));
        mvc.perform(get("/recommendations").locale(java.util.Locale.forLanguageTag("pt-BR"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("content-v1")))
                .andExpect(content().string(containsString("Ordenação por afinidade")))
                .andExpect(content().string(containsString("Sua avaliação usada: Amei")))
                .andExpect(content().string(containsString("Compartilha gênero")))
                .andExpect(content().string(containsString("&lt;script&gt;origem")))
                .andExpect(content().string(containsString("&lt;script&gt;gênero")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("Consulta gerada em (UTC)")));
        verify(service, never()).refresh();
    }

    @Test void negativeOnlyAffinityDoesNotInventAPositiveReason() throws Exception {
        var genre = new Named("Q900010", "Ficção científica");
        var film = new Film("Q900001", "Candidato fictício", null, null, null, null, List.of(genre), List.of(), 1);
        var pool = new Pool(List.of(new Candidate(new Snapshot(film, NOW, NOW.plusSeconds(86400)), null, 0)), 1, 0, null, NOW);
        when(service.recommendations()).thenReturn(ContentRanking.rank(pool,
                List.of(new Evidence(UUID.randomUUID(), film, 0, List.of()))));
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Afinidade positiva insuficiente")))
                .andExpect(content().string(not(containsString("Compartilha gênero"))))
                .andExpect(content().string(not(containsString("Sua avaliação usada"))));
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

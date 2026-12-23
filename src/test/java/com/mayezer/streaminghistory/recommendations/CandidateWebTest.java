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
    @MockitoBean RecommendationRatingService ratings;

    @BeforeEach void setup() {
        when(service.enabled()).thenReturn(true);
        when(service.automaticStatus()).thenReturn(new AutomaticStatus(false, "DISABLED", "Desativado.", null, null));
        when(service.interests(anyString())).thenReturn(java.util.Map.of());
        when(availability.cached(anyList())).thenAnswer(call -> {
            java.util.Map<String, View> views = new java.util.HashMap<>();
            List<String> ids = call.getArgument(0);
            for (String id : ids) views.put(id, new View(null, null, true, false));
            return views;
        });
        setPool(new Pool(List.of(), 0, 0, null, NOW));
    }

    void setPool(Pool pool) { when(service.recommendations()).thenReturn(ContentRanking.rank(pool, List.of())); }

    @Test void rewatchHasItsOwnTabRatingLabelsPaginationAndFormReturnPath() throws Exception {
        var film = new Film("Q900001", "Filme fictício", null, 2026, null, null, List.of(), List.of(), 1);
        var candidate = new Candidate(new Snapshot(film, NOW, NOW.plusSeconds(86400)), UUID.randomUUID(), 1, 100);
        var items = java.util.Collections.nCopies(26, new Suggestion(candidate, 9.5, List.of()));
        when(service.rewatchRecommendations()).thenReturn(new Ranking(new Pool(List.of(candidate), 26, 0, null, NOW),
                items, Mode.PERSONALIZED, "content-v1"));
        mvc.perform(get("/recommendations/rewatch")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Rever filmes que já assistiu")))
                .andExpect(content().string(containsString("Minha avaliação: Amei")))
                .andExpect(content().string(containsString("Alterar minha avaliação")))
                .andExpect(content().string(containsString("page=1")))
                .andExpect(content().string(containsString("name=\"rewatch\" value=\"true\"")))
                .andExpect(content().string(not(containsString("Atualizar candidatos</button>"))));
        mvc.perform(get("/recommendations/rewatch").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(post("/recommendations/Q900001/interest").with(csrf()).param("strategy", "content-v1").param("rewatch", "true"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations/rewatch"));
        verify(service).markInterest("Q900001", "content-v1", true);
        mvc.perform(post("/recommendations/Q900001/rating").with(csrf()).param("score", "10").param("version", "1").param("rewatch", "true"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations/rewatch"));
    }

    @Test void automaticLearningStatusIsPrivateAndThePagePollsOnlyWhenEnabled() throws Exception {
        when(service.automaticStatus()).thenReturn(new AutomaticStatus(true, "RUNNING", "Atualizando.", "ridge-v2-0123456789abcdef", NOW));
        mvc.perform(get("/recommendations/learning")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.state").value("RUNNING"))
                .andExpect(jsonPath("$.version").value("ridge-v2-0123456789abcdef"));
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-auto-learning=\"true\"")))
                .andExpect(content().string(containsString("/js/recommendations.js")));
    }

    @Test void interestButtonsAndCounterUseTheCurrentStrategyAndPersistedState() throws Exception {
        var film = new Film("Q900001", "<Filme fictício>", null, 2026, null, null, List.of(), List.of(), 1);
        setPool(new Pool(List.of(new Candidate(new Snapshot(film, NOW, NOW.plusSeconds(86400)), null, 0)), 1, 0, null, NOW));
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tenho interesse")))
                .andExpect(content().string(containsString("Interesse registrado em 0 recomendações nesta versão.")))
                .andExpect(content().string(containsString("name=\"strategy\" value=\"content-v1\"")))
                .andExpect(content().string(containsString("Já assisti — dar nota")))
                .andExpect(content().string(containsString("/recommendations/Q900001/rating")))
                .andExpect(content().string(not(containsString("<Filme fictício>"))));
        UUID interestId = UUID.randomUUID();
        when(service.interests("content-v1")).thenReturn(java.util.Map.of("Q900001", new Interest(interestId, "Q900001", 0, NOW)));
        mvc.perform(get("/recommendations")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Interesse registrado em 1 recomendações nesta versão.")))
                .andExpect(content().string(containsString("Desfazer interesse em")))
                .andExpect(content().string(containsString(interestId.toString())))
                .andExpect(content().string(not(containsString(">Tenho interesse</button>"))));
    }

    @Test void interestAndRatingMutationsRequireCsrfAndSameOrigin() throws Exception {
        for (String path : List.of("/recommendations/Q900001/interest", "/recommendations/Q900001/interest/delete", "/recommendations/Q900001/rating")) {
            mvc.perform(post(path)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        }
        verify(service, never()).markInterest(any(), any());
        verify(service, never()).undoInterest(any(), any(), any());
        verifyNoInteractions(ratings);
        mvc.perform(post("/recommendations/Q900001/interest").with(csrf()).param("strategy", "content-v1"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations"));
        UUID id = UUID.randomUUID();
        mvc.perform(post("/recommendations/Q900001/interest/delete").with(csrf()).param("strategy", "content-v1").param("interestId", id.toString()))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations"));
        verify(service).markInterest("Q900001", "content-v1");
        verify(service).undoInterest("Q900001", "content-v1", id);
        mvc.perform(post("/recommendations/Q900001/interest/delete").with(csrf()).param("strategy", "content-v1").param("interestId", "invalid"))
                .andExpect(status().isBadRequest());
    }

    @Test void watchedRatingFormUsesExistingChoicesAndAllowsAnUnknownDate() throws Exception {
        var film = new Film("Q900001", "<Filme fictício>", null, 2026, null, null, List.of(), List.of(), 1);
        var candidate = new Candidate(new Snapshot(film, NOW, NOW.plusSeconds(86400)), null, 0);
        when(ratings.form("Q900001")).thenReturn(new RecommendationRatingService.Form(candidate,
                new com.mayezer.streaminghistory.ratings.PersonalRating(null, null, null, 0)));
        mvc.perform(get("/recommendations/Q900001/rating")).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;Filme fictício&gt;")))
                .andExpect(content().string(containsString("Não lembro a data")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("Amei")))
                .andExpect(content().string(containsString("name=\"score\" value=\"10,0\"")));
        mvc.perform(post("/recommendations/Q900001/rating").with(csrf()).param("score", "7,5").param("version", "0"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/recommendations"));
        verify(ratings).save("Q900001", "7,5", 0L, null);
        mvc.perform(post("/recommendations/Q900001/rating").with(csrf()).param("score", "10").param("version", "1").param("date", "2026-12-01"))
                .andExpect(status().isSeeOther());
        verify(ratings).save("Q900001", "10", 1L, java.time.LocalDate.of(2026, 12, 1));
        mvc.perform(post("/recommendations/Q900001/rating").with(csrf()).param("score", "10").param("date", "invalid"))
                .andExpect(status().isBadRequest());
    }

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

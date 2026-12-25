package com.mayezer.streaminghistory.recommendations;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import static com.mayezer.streaminghistory.recommendations.CandidateData.*;
import static com.mayezer.streaminghistory.recommendations.RecommendationComparisonTest.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CandidateController.class)
@Import(SecurityConfiguration.class)
class RecommendationComparisonWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean CandidateService candidates;
    @MockitoBean AvailabilityService availability;
    @MockitoBean RecommendationRatingService ratings;

    @Test void showsVersionsOverlapCoverageAndRealOfflineMetricsWithPrivateAccessibleHtml() throws Exception {
        var pool = pool(12);
        var status = new ModelStatus("ACTIVE", "Modelo ativo.", VERSION, NOW, 5.0, 6,
                new ModelMetrics(2, 2.5, 3), new ModelMetrics(2, 4, 3.5));
        when(candidates.comparison()).thenReturn(RecommendationComparison.compare(trained(pool, status), content(pool)));
        mvc.perform(get("/recommendations/comparison").locale(java.util.Locale.forLanguageTag("pt-BR"))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().string(containsString("Pular para o conteúdo")))
                .andExpect(content().string(containsString("caption>Composição das listas")))
                .andExpect(content().string(containsString("12 candidatos elegíveis de 12")))
                .andExpect(content().string(containsString(VERSION)))
                .andExpect(content().string(containsString("content-v1")))
                .andExpect(content().string(containsString("general-id-v1")))
                .andExpect(content().string(containsString("&lt;Filme homônimo&gt;")))
                .andExpect(content().string(not(containsString("<Filme homônimo>"))))
                .andExpect(content().string(containsString("MAE Ridge")))
                .andExpect(content().string(containsString("2,5000")))
                .andExpect(content().string(containsString("4,0000")))
                .andExpect(content().string(containsString("MAE média do treino")))
                .andExpect(content().string(containsString("Metadados desatualizados")))
                .andExpect(content().string(containsString("Conjunto desatualizado")))
                .andExpect(content().string(containsString("A última consulta ao catálogo falhou")))
                .andExpect(content().string(containsString("2 itens de importação")))
                .andExpect(content().string(containsString("não há Precision@K, Recall@K ou ganho")))
                .andExpect(content().string(not(containsString("<form"))));
        verifyNoInteractions(availability, ratings);
        verify(candidates).comparison();
        verifyNoMoreInteractions(candidates);
    }

    @Test void automaticAndUpdatingModelsNeverClaimIndependentQualityMetrics() throws Exception {
        var pool = pool(2);
        for (String state : List.of("ACTIVE", "UPDATING")) {
            var status = new ModelStatus(state, "Último modelo válido.", VERSION, NOW, 5.0, 10, null, null);
            when(candidates.comparison()).thenReturn(RecommendationComparison.compare(trained(pool, status), content(pool)));
            mvc.perform(get("/recommendations/comparison")).andExpect(status().isOk())
                    .andExpect(content().string(containsString("não possui avaliação independente")))
                    .andExpect(content().string(containsString("Não há nova medida de qualidade")))
                    .andExpect(content().string(not(containsString("<th scope=\"col\">MAE Ridge"))))
                    .andExpect(content().string(containsString("Modelo em uso")));
        }
    }

    @Test void absentInvalidStaleAndEmptyStatesRemainHonestAndReadOnly() throws Exception {
        var pool = pool(0);
        var baseline = content(pool);
        for (String state : List.of("ABSENT", "INVALID", "STALE")) {
            var status = new ModelStatus(state, "<Modelo indisponível>", null, null, null, 0, null, null);
            when(candidates.comparison()).thenReturn(RecommendationComparison.compare(
                    new Ranking(pool, baseline.items(), baseline.mode(), "content-v1", status), baseline));
            mvc.perform(get("/recommendations/comparison")).andExpect(status().isOk())
                    .andExpect(content().string(containsString("Não há candidatos elegíveis para comparar")))
                    .andExpect(content().string(containsString("Não há métricas de um artefato válido")))
                    .andExpect(content().string(containsString("&lt;Modelo indisponível&gt;")))
                    .andExpect(content().string(not(containsString("Modelo em uso</h2>"))));
        }
        verifyNoInteractions(availability, ratings);
    }

    @Test void foreignOriginsAreRejectedAndDatabaseErrorsRemainSanitized() throws Exception {
        mvc.perform(get("/recommendations/comparison").header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(candidates);
        when(candidates.comparison()).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("PRIVATE-FAILURE"));
        mvc.perform(get("/recommendations/comparison")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("PRIVATE-FAILURE"))));
    }
}

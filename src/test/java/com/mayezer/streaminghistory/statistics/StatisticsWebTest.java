package com.mayezer.streaminghistory.statistics;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import static com.mayezer.streaminghistory.statistics.StatisticsData.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(StatisticsController.class)
@Import(SecurityConfiguration.class)
class StatisticsWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean StatisticsService service;

    @Test void rendersPrivateAccessibleStatisticsAndEscapesMetadata() throws Exception {
        when(service.report(any())).thenReturn(new Report(new Summary(2, 3, 2, new BigDecimal("5.125"), 1),
                List.of(new Period(2026, 2, 2)), List.of(new Genre("Q123", "<script>gênero</script>", 2, 3)), Instant.EPOCH));
        mvc.perform(get("/statistics").param("from", "2026-01-01").param("to", "2026-12-31"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(content().string(containsString("class=\"skip-link\" href=\"#conteudo\"")))
                .andExpect(content().string(containsString("<main id=\"conteudo\" tabindex=\"-1\"")))
                .andExpect(content().string(containsString("href=\"/statistics\"")))
                .andExpect(content().string(containsString("name=\"from\" value=\"2026-01-01\"")))
                .andExpect(content().string(containsString("name=\"to\" value=\"2026-12-31\"")))
                .andExpect(content().string(containsString("5,13")))
                .andExpect(content().string(containsString("&lt;script&gt;gênero&lt;/script&gt;")))
                .andExpect(content().string(not(containsString("<script>gênero"))))
                .andExpect(content().string(containsString("fora do período selecionado")));
        verify(service).report(new Filter(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)));
    }

    @Test void emptyHistoryExplainsMissingRatingsAndDatesWithoutInventingZero() throws Exception {
        when(service.report(any())).thenReturn(new Report(new Summary(0, 0, 0, null, 0), List.of(), List.of(), Instant.EPOCH));
        mvc.perform(get("/statistics")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Sem avaliações")))
                .andExpect(content().string(containsString("Nenhuma visualização registrada para este período")))
                .andExpect(content().string(containsString("incluída(s) no resumo")))
                .andExpect(content().string(not(containsString("<table>"))));
    }

    @Test void malformedDatesFailBeforeTheServiceAndDatabaseFailuresStayPrivate() throws Exception {
        for (String date : List.of("inválida", "2026-02-30"))
            mvc.perform(get("/statistics").param("from", date)).andExpect(status().isBadRequest())
                    .andExpect(content().string(containsString("Período inválido")));
        verifyNoInteractions(service);
        when(service.report(any())).thenThrow(new DataAccessResourceFailureException("private database credential"));
        mvc.perform(get("/statistics")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(containsString("Não foi possível acessar o banco")))
                .andExpect(content().string(not(containsString("private database credential"))));
    }
}

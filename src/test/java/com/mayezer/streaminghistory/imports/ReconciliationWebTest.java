package com.mayezer.streaminghistory.imports;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryData.*;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static com.mayezer.streaminghistory.imports.ImportData.*;
import static org.mockito.Mockito.*;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ReconciliationController.class)
@Import(SecurityConfiguration.class)
class ReconciliationWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean ReconciliationService service;
    @MockitoBean ImportWorker worker;
    @MockitoBean HistoryService history;
    final UUID batch = UUID.randomUUID(), id = UUID.randomUUID(), movie = UUID.randomUUID(), event = UUID.randomUUID(), receipt = UUID.randomUUID();
    String path() { return "/imports/" + batch + "/items/" + id; }
    void review(boolean resolved, boolean suppressed) {
        var item = new Item(2, "<script>", "<script>", "1/2/26", LocalDate.of(2026, 1, 2),
                resolved ? State.ADDED : State.PENDING_DUPLICATE, null, id, 3, resolved ? receipt : null);
        var r = new Receipt(receipt, suppressed ? null : event, suppressed, 2, "pessoal");
        var e = new EventChoice(event, movie, "<script>", 2026, item.observedDate(), "DATE", "UNKNOWN", "IMPORTED", 4, 2, "Somente data · Conclusão desconhecida · Plataforma: Netflix");
        when(service.review(batch, id, movie, 0, 0)).thenReturn(new Review(batch, item, resolved ? r : null,
                resolved && !suppressed ? e : null, new Page<>(List.of(new ReceiptChoice(r, suppressed ? null : e)), 0, 1), new Page<>(List.of(e), 0, 1)));
        when(history.search("<script>", null, 0)).thenReturn(new Page<>(List.of(new Movie(movie, "<script>", 2026)), 0, 1));
        when(history.movie(movie)).thenReturn(new Movie(movie, "<script>", 2026));
    }
    @Test void rendersPendingReviewWithEscapedCandidatesRealFormsAndCsrf() throws Exception {
        review(false, false);
        mvc.perform(get(path()).param("movieId", movie.toString())).andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("Confirmar nova sessão distinta")))
                .andExpect(content().string(containsString("Confirmar a mesma origem / duplicado")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
    }
    @Test void rendersSharedSourceCorrectionsAndExplicitSuppressionRecreation() throws Exception {
        review(true, false);
        mvc.perform(get(path()).param("movieId", movie.toString())).andExpect(status().isOk())
                .andExpect(content().string(containsString("Corrigir a obra da visualização inteira")))
                .andExpect(content().string(containsString("Destacar esta origem")));
        review(true, true);
        mvc.perform(get(path()).param("movieId", movie.toString())).andExpect(status().isOk())
                .andExpect(content().string(containsString("Recriar explicitamente")));
    }
    @Test void allMutationsRequireCsrfAndRejectExternalOrigin() throws Exception {
        mvc.perform(post(path()).param("action", "IGNORE")).andExpect(status().isForbidden());
        mvc.perform(post(path()).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        mvc.perform(post("/imports/" + batch + "/process")).andExpect(status().isForbidden());
        verifyNoInteractions(service, worker);
        mvc.perform(post(path()).with(csrf()).param("version", "0").param("action", "IGNORE")
                .param("confirmed", "true").param("reason", "episódio")).andExpect(status().isSeeOther()).andExpect(redirectedUrl(path()));
        mvc.perform(post("/imports/" + batch + "/process").with(csrf())).andExpect(status().isSeeOther());
        verify(worker).start(batch);
    }
    @Test void malformedAndStaleDecisionsAreClearErrors() throws Exception {
        mvc.perform(post(path()).with(csrf()).param("version", "0").param("action", "WRONG")).andExpect(status().isUnprocessableContent());
        mvc.perform(post(path()).with(csrf()).param("version", "0").param("action", "CORRECT").param("date", "2026-02-30"))
                .andExpect(status().isUnprocessableContent());
        doThrow(new HistoryProblem(409, "Recarregue")).when(service).decide(eq(batch), eq(id), any());
        mvc.perform(post(path()).with(csrf()).param("version", "3").param("action", "NEW")).andExpect(status().isConflict());
    }
}

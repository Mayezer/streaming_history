package com.mayezer.streaminghistory.frontend;

import java.util.UUID;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryService;
import com.mayezer.streaminghistory.history.HistoryProblem;
import com.mayezer.streaminghistory.history.HistoryData.*;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FrontendMovieController.class)
@Import(SecurityConfiguration.class)
class FrontendMovieWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean FrontendMovieService service;
    @MockitoBean HistoryService history;
    static final UUID MOVIE = UUID.randomUUID(), EVENT = UUID.randomUUID(), COMMAND = UUID.randomUUID();
    static final String TYPE = "application/x-www-form-urlencoded";

    @Test void newMovieEmitsPrivateSessionCsrfAndDistinctCommandsWithoutWriting() throws Exception {
        var first = mvc.perform(get("/api/frontend/movies/new")).andExpect(status().isOk())
                .andExpect(jsonPath("$.commandId").isString()).andExpect(jsonPath("$.csrf.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.csrf.token").isString())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-")))).andReturn();
        mvc.perform(get("/api/frontend/movies/new")).andExpect(status().isOk())
                .andExpect(content().string(not(equalTo(first.getResponse().getContentAsString()))));
        verifyNoInteractions(history, service);
    }

    @Test void creationDelegatesTheCommandAndDoesNotInventAMissingYear() throws Exception {
        when(history.createMovie(COMMAND, "Mesmo título", null)).thenReturn(MOVIE);
        mvc.perform(post("/api/frontend/movies").with(csrf()).contentType(TYPE)
                .param("commandId", COMMAND.toString()).param("title", "Mesmo título").param("year", ""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.movieId").value(MOVIE.toString()));
        verify(history).createMovie(COMMAND, "Mesmo título", null);
    }

    @Test void malformedCreationFieldsAreSafeAndDoNotWrite() throws Exception {
        mvc.perform(post("/api/frontend/movies").with(csrf()).contentType(TYPE)
                .param("commandId", COMMAND.toString()).param("title", "Teste").param("year", "2.5"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.message").value(containsString("Ano:")));
        for (String path : new String[]{"/api/frontend/movies/not-a-uuid", "/api/frontend/movies/" + MOVIE + "?page=1.5", "/api/frontend/viewings/new?movieId=invalid"})
            mvc.perform(get(path)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.reference").isString());
        verifyNoInteractions(history, service);
    }

    @Test void viewingPostsPreserveBoundPrecisionFieldsVersionsAndConfirmations() throws Exception {
        when(history.edit(eq(EVENT), any())).thenReturn(MOVIE);
        mvc.perform(post("/api/frontend/viewings/" + EVENT + "/edit").with(csrf()).contentType(TYPE)
                .param("movieId", MOVIE.toString()).param("commandId", COMMAND.toString()).param("version", "9007199254740993")
                .param("observedDate", "2026-12-01").param("timePrecision", "DATE").param("completion", "INCOMPLETE")
                .param("platform", "Plataforma fictícia").param("confirmRepeat", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.movieId").value(MOVIE.toString()));
        verify(history).edit(eq(EVENT), argThat(form -> form.version() == 9007199254740993L
                && form.observedDate().equals(LocalDate.of(2026,12,1)) && form.timePrecision() == Precision.DATE
                && form.localTime() == null && form.completion() == Completion.INCOMPLETE && form.confirmRepeat()));
        when(history.delete(EVENT, 7L, true)).thenReturn(MOVIE);
        mvc.perform(post("/api/frontend/viewings/" + EVENT + "/delete").with(csrf()).contentType(TYPE)
                .param("version", "7").param("confirmed", "true")).andExpect(status().isOk());
        verify(history).delete(EVENT, 7L, true);
    }

    @Test void invalidViewingBindingStopsBeforeMutationAndJavaErrorsKeepTheirStatus() throws Exception {
        for (String field : new String[]{"observedDate", "localTime", "timePrecision", "completion", "version"})
            mvc.perform(post("/api/frontend/viewings").with(csrf()).contentType(TYPE)
                    .param("movieId", MOVIE.toString()).param(field, "invalid"))
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.message").value(containsString("Campos inválidos")));
        verifyNoInteractions(history);
        when(history.edit(eq(EVENT), any())).thenThrow(new HistoryProblem(409, "Versão alterada. Recarregue."));
        mvc.perform(post("/api/frontend/viewings/" + EVENT + "/edit").with(csrf()).contentType(TYPE))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Versão alterada. Recarregue."));
        when(history.delete(EVENT, 0L, false)).thenThrow(new HistoryProblem(422, "Confirme a exclusão."));
        mvc.perform(post("/api/frontend/viewings/" + EVENT + "/delete").with(csrf()).contentType(TYPE).param("version", "0"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test void csrfHostAndOriginProtectionsApplyToEveryMutation() throws Exception {
        for (String path : new String[]{"/api/frontend/movies", "/api/frontend/viewings", "/api/frontend/viewings/" + EVENT + "/edit", "/api/frontend/viewings/" + EVENT + "/delete"}) {
            mvc.perform(post(path).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf().useInvalidToken()).contentType(TYPE)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).contentType(TYPE).header("Origin", "https://example.com")).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf()).contentType(TYPE).with(request -> { request.setServerName("example.com"); return request; })).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/frontend/movies/new").header("Origin", "https://example.com")).andExpect(status().isForbidden());
        verifyNoInteractions(history, service);
    }

    @Test void missingAndDatabaseFailuresAreSanitizedPrivateJson() throws Exception {
        when(service.movie(MOVIE, 0)).thenThrow(new HistoryProblem(404, "Filme não encontrado."));
        mvc.perform(get("/api/frontend/movies/" + MOVIE)).andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Filme não encontrado."));
        doThrow(new DataAccessResourceFailureException("PRIVATE_SQL_AND_PASSWORD")).when(history).createMovie(org.mockito.Mockito.any(UUID.class), anyString(), any());
        mvc.perform(post("/api/frontend/movies").with(csrf()).contentType(TYPE).param("commandId", COMMAND.toString()).param("title", "Teste"))
                .andExpect(status().isServiceUnavailable()).andExpect(content().string(not(containsString("PRIVATE_SQL_AND_PASSWORD"))))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }
}

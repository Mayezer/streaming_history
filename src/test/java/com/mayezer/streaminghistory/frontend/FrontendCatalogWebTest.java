package com.mayezer.streaminghistory.frontend;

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
import com.mayezer.streaminghistory.catalog.CatalogService;
import com.mayezer.streaminghistory.availability.AvailabilityService;
import com.mayezer.streaminghistory.availability.AvailabilityData;
import com.mayezer.streaminghistory.history.HistoryProblem;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(FrontendCatalogController.class)
@Import(SecurityConfiguration.class)
class FrontendCatalogWebTest {
    static final String BASE = "/api/frontend/catalog/", ID = "Q9997761", TYPE = "application/x-www-form-urlencoded";
    @Autowired MockMvc mvc;
    @MockitoBean FrontendCatalogService forms;
    @MockitoBean CatalogService catalog;
    @MockitoBean AvailabilityService availability;
    @MockitoBean com.mayezer.streaminghistory.recommendations.CandidateService candidates;
    @MockitoBean com.mayezer.streaminghistory.media.PosterService posters;
    @MockitoBean com.mayezer.streaminghistory.media.SynopsisService synopses;

    @Test void localGetExposesSessionCsrfAndPrivateHeadersWithoutExternalActions() throws Exception {
        when(forms.search(eq(""), isNull(), eq(0), isNull(), any(), isNull())).thenAnswer(call ->
                new FrontendCatalog.Search("", null, 0, false, false, List.of(), null, true, null, call.getArgument(4)));
        mvc.perform(get(BASE + "search")).andExpect(status().isOk()).andExpect(jsonPath("$.consulted").value(false))
                .andExpect(jsonPath("$.csrf.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.csrf.token").isString()).andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-inline"))));
        mvc.perform(get(BASE + ID).param("refresh", "true")).andExpect(status().isOk());
        mvc.perform(get("/api/frontend/recommendations/" + ID + "/availability")).andExpect(status().isOk());
        verifyNoInteractions(catalog, availability);
    }
    @Test void everyExternalOrIdentityPostRequiresCsrf() throws Exception {
        for (String path : List.of(BASE + "search", BASE + "update", BASE + ID + "/refresh", BASE + ID + "/select",
                "/api/frontend/recommendations/" + ID + "/availability"))
            mvc.perform(post(path).contentType(TYPE)).andExpect(status().isForbidden());
        verifyNoInteractions(catalog, availability, forms, candidates);
    }
    @Test void identitySelectionPreservesExactRevisionAndTargetAndRequiresExplicitConfirmation() throws Exception {
        UUID target = UUID.randomUUID();
        when(catalog.selectReviewed(ID, target, true, 9007199254740993L)).thenReturn(target);
        mvc.perform(post(BASE + ID + "/select").with(csrf()).contentType(TYPE).param("movieId", target.toString())
                .param("confirmed", "true").param("revision", "9007199254740993"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.movieId").value(target.toString()));
        verify(catalog).selectReviewed(ID, target, true, 9007199254740993L);
        when(catalog.selectReviewed(ID, null, false, null)).thenThrow(new HistoryProblem(422, "Confirme a obra."));
        mvc.perform(post(BASE + ID + "/select").with(csrf()).contentType(TYPE))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.message").value("Confirme a obra."));
    }
    @Test void explicitActionsDelegateToExistingServicesAndValidateSearchContextBeforeProvider() throws Exception {
        mvc.perform(post(BASE + "search").with(csrf()).contentType(TYPE).param("title", "Fictício").param("page", "2"))
                .andExpect(status().isOk());
        var order = inOrder(forms, catalog);
        order.verify(forms).search(eq("Fictício"), isNull(), eq(2), isNull(), any(), isNull());
        order.verify(catalog).search("Fictício", null, 2);
        when(catalog.detail(ID, true)).thenReturn(new com.mayezer.streaminghistory.catalog.CatalogData.Detail(null, "Cache anterior"));
        mvc.perform(post(BASE + ID + "/refresh").with(csrf()).contentType(TYPE)).andExpect(status().isOk());
        verify(forms).detail(eq(ID), isNull(), any(), eq("Cache anterior"));
        when(availability.lookup(ID)).thenReturn(new AvailabilityData.View(null, "Fonte desativada", false, false));
        mvc.perform(post("/api/frontend/recommendations/" + ID + "/availability").with(csrf()).contentType(TYPE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.known").value(false)).andExpect(jsonPath("$.enabled").value(false));
        verify(availability).lookup(ID);
    }
    @Test void invalidBindingAndContextRejectBeforeAnyExternalCall() throws Exception {
        mvc.perform(get(BASE + "search").param("year", "abc")).andExpect(status().isBadRequest());
        mvc.perform(post(BASE + ID + "/select").with(csrf()).contentType(TYPE).param("revision", "1.5"))
                .andExpect(status().isBadRequest());
        when(forms.search(eq("Fictício"), isNull(), eq(0), any(), any(), isNull()))
                .thenThrow(new HistoryProblem(404, "Filme local não encontrado."));
        mvc.perform(post(BASE + "search").with(csrf()).contentType(TYPE).param("title", "Fictício").param("movieId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        verifyNoInteractions(catalog, availability);
    }
    @Test void successfulMetadataRefreshAlsoPersistsTheAssociatedArtwork() throws Exception {
        when(catalog.detail(ID, true)).thenReturn(new com.mayezer.streaminghistory.catalog.CatalogData.Detail(null, null));
        mvc.perform(post(BASE + ID + "/refresh").with(csrf()).contentType(TYPE)).andExpect(status().isOk());
        var order = inOrder(catalog, synopses, posters);
        order.verify(catalog).detail(ID, true);
        order.verify(synopses).refresh(ID);
        order.verify(posters).refresh(ID);
    }
    @Test void disabledOrCoolingArtworkDoesNotDiscardRefreshedMetadata() throws Exception {
        when(catalog.detail(ID, true)).thenReturn(new com.mayezer.streaminghistory.catalog.CatalogData.Detail(null, null));
        when(posters.refresh(ID)).thenThrow(new HistoryProblem(503, "Imagens desativadas"));
        mvc.perform(post(BASE + ID + "/refresh").with(csrf()).contentType(TYPE)).andExpect(status().isOk());
        verify(forms, times(2)).detail(eq(ID), isNull(), any(), isNull());
    }
    @Test void conflictsAndUnexpectedErrorsUseSafeJson() throws Exception {
        when(catalog.selectReviewed(ID, null, true, 7L)).thenThrow(new HistoryProblem(409, "Metadados mudaram. Recarregue."));
        mvc.perform(post(BASE + ID + "/select").with(csrf()).contentType(TYPE).param("confirmed", "true").param("revision", "7"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Metadados mudaram. Recarregue."));
        when(forms.detail(eq(ID), isNull(), any(), isNull())).thenThrow(new DataAccessResourceFailureException("secret /private/path"));
        mvc.perform(get(BASE + ID)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reference").isString())
                .andExpect(content().string(not(containsString("secret"))));
        when(availability.lookup(ID)).thenThrow(new IllegalStateException("secret-token"));
        mvc.perform(post("/api/frontend/recommendations/" + ID + "/availability").with(csrf()).contentType(TYPE))
                .andExpect(status().isInternalServerError()).andExpect(content().string(not(containsString("secret"))));
    }
    @Test void poolReadNeverRefreshesAndExplicitPostDelegatesExistingService() throws Exception {
        mvc.perform(get(BASE + "update")).andExpect(status().isOk());
        verify(candidates, never()).refresh(anyString(), anyBoolean());
        mvc.perform(post(BASE + "update").with(csrf()).contentType(TYPE)).andExpect(status().isOk());
        verify(candidates).refresh("ALL", false);
        doThrow(new HistoryProblem(429, "Aguarde um minuto entre tentativas.")).when(candidates).refresh("ALL", false);
        mvc.perform(post(BASE + "update").with(csrf()).contentType(TYPE)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Aguarde um minuto entre tentativas."));
    }

}

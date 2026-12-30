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
import com.mayezer.streaminghistory.history.HistoryData.Filter;
import com.mayezer.streaminghistory.history.HistoryProblem;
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
    @MockitoBean FrontendDiscoveryService discovery;

    @Test void localMoviesKeepExplicitIdentitiesPaginationAndPrivateHeaders() throws Exception {
        UUID id = UUID.randomUUID();
        var filter = new FrontendMovies.Filter("Mesmo título", 2026, 1);
        when(service.movies(filter)).thenReturn(new FrontendMovies(
                List.of(new FrontendMovies.Movie(id, "Mesmo título", null)), 1, 26, false));
        mvc.perform(get("/api/frontend/movies/search").param("title", "Mesmo título").param("year", "2026").param("page", "1"))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.items[0].title").value("Mesmo título"))
                .andExpect(jsonPath("$.items[0].year").isEmpty())
                .andExpect(jsonPath("$.number").value(1)).andExpect(jsonPath("$.total").value(26))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.items[0].score").doesNotExist())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))));
        verify(service).movies(filter);
    }

    @Test void malformedLocalSearchParametersAreRejectedBeforeReading() throws Exception {
        for (String query : List.of("year=not-a-year", "year=1.5", "year=2147483648", "page=one", "page=1.5", "page=2147483648")) {
            mvc.perform(get("/api/frontend/movies/search?" + query)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.reference").isString())
                    .andExpect(content().string(not(containsString("NumberFormatException"))));
        }
        verifyNoInteractions(service);
    }

    @Test void localSearchDomainAndDatabaseFailuresStaySafeAndRecoverable() throws Exception {
        when(service.movies(any())).thenThrow(new HistoryProblem(400, "Ano de busca inválido."));
        mvc.perform(get("/api/frontend/movies/search?year=0")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ano de busca inválido."));
        doThrow(new DataAccessResourceFailureException("PRIVATE_DB_PATH")).when(service).movies(any());
        mvc.perform(get("/api/frontend/movies/search")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("PRIVATE_DB_PATH"))));
    }

    @Test void localSearchRetainsHostOriginReadOnlyMethodsAndDeepLinkRecovery() throws Exception {
        String path = "/api/frontend/movies/search";
        mvc.perform(get(path).header("Origin", "https://example.com")).andExpect(status().isForbidden());
        mvc.perform(get(path).with(request -> { request.setServerName("example.com"); return request; })).andExpect(status().isForbidden());
        mvc.perform(post(path)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf())).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/app/movies/search?title=Mesmo&page=1")).andExpect(forwardedUrl("/ui/index.html"));
        verifyNoInteractions(service);
    }

    @Test void discoveryAndRewatchExposePrivateJsonAndPreservePageBinding() throws Exception {
        var result = new FrontendRecommendations(true, "EMPTY", "content-v1", null,
                new FrontendRecommendations.Learning(false, "DISABLED", "Desativado", null),
                new FrontendRecommendations.Pool(0, 0, 0, null, false, Instant.EPOCH, 1985, java.util.Map.of(), java.util.Map.of()),
                new com.mayezer.streaminghistory.recommendations.CandidateData.Diversity("director-2-in-10-v1", 0, 0, 0, 0, 0),
                List.of(), 1, 0, false, 0, false, false);
        when(discovery.recommendations(true, 1)).thenReturn(result);
        when(discovery.recommendations(false, 0)).thenReturn(result);
        when(discovery.recommendations(false, 1)).thenReturn(result);
        for (String path : List.of("/api/frontend/recommendations", "/api/frontend/recommendations?page=1",
                "/api/frontend/recommendations/rewatch?page=1")) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andExpect(jsonPath("$.mode").value("EMPTY"))
                    .andExpect(jsonPath("$.strategy").value("content-v1"))
                    .andExpect(jsonPath("$.pool.generatedAt").value("1970-01-01T00:00:00Z"))
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))))
                    .andExpect(header().string("X-Frame-Options", "DENY"));
        }
        verify(discovery).recommendations(false, 0);
        verify(discovery).recommendations(false, 1);
        verify(discovery).recommendations(true, 1);
    }

    @Test void malformedRecommendationPagesAreRejectedBeforeReadingTheRanking() throws Exception {
        for (String page : List.of("1.5", "not-a-page", "2147483648")) {
            mvc.perform(get("/api/frontend/recommendations").param("page", page))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Página inválida."));
            mvc.perform(get("/api/frontend/recommendations/rewatch").param("page", page))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Página inválida."))
                    .andExpect(jsonPath("$.reference").isString());
        }
        verifyNoInteractions(discovery);
    }

    @Test void discoveryDomainDatabaseAndUnexpectedErrorsStaySafeAndRecoverable() throws Exception {
        when(discovery.recommendations(true, -1)).thenThrow(new HistoryProblem(400, "Página inválida."));
        mvc.perform(get("/api/frontend/recommendations/rewatch?page=-1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Página inválida."));
        when(discovery.recommendations(false, 0)).thenThrow(new DataAccessResourceFailureException("PRIVATE_DATABASE_DETAILS"));
        mvc.perform(get("/api/frontend/recommendations")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("PRIVATE_DATABASE_DETAILS"))));
        doThrow(new IllegalStateException("PRIVATE_ARTIFACT_PATH")).when(discovery).recommendations(false, 0);
        mvc.perform(get("/api/frontend/recommendations")).andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("PRIVATE_ARTIFACT_PATH"))));
    }

    @Test void discoveryKeepsHostOriginCsrfReadOnlyMethodsAndDeepLinks() throws Exception {
        for (String path : List.of("/api/frontend/recommendations", "/api/frontend/recommendations/rewatch")) {
            mvc.perform(get(path).header("Origin", "https://example.com")).andExpect(status().isForbidden());
            mvc.perform(get(path).with(request -> { request.setServerName("example.com"); return request; })).andExpect(status().isForbidden());
            mvc.perform(post(path)).andExpect(status().isForbidden());
            mvc.perform(post(path).with(csrf())).andExpect(status().isMethodNotAllowed());
        }
        for (String path : List.of("/app/recommendations", "/app/recommendations/rewatch?page=1"))
            mvc.perform(get(path)).andExpect(forwardedUrl("/ui/index.html"));
        verifyNoInteractions(discovery);
    }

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
                .andExpect(jsonPath("$.message").value(containsString("Não foi possível concluir a solicitação")))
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

    @Test void historyBindsEveryExistingFilterAndExposesOnlyTheBoundedReadContract() throws Exception {
        var filter = new Filter("Filme & ficção", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 25),
                "Netflix", 2L, 7L, "count", 1, "0", "7,5", false, "Q123", "Q456");
        when(service.history(filter)).thenReturn(new FrontendHistory(List.of(
                new FrontendHistory.Movie(UUID.randomUUID(), "Mesmo título", null, 3, null, "Deslike")),
                1, 26, false, FrontendHistory.reactionOptions()));
        mvc.perform(get("/api/frontend/history").param("title", filter.title()).param("from", "2026-01-01")
                .param("to", "2026-12-25").param("platform", "Netflix").param("minCount", "2").param("maxCount", "7")
                .param("sort", "count").param("page", "1").param("minRating", "0").param("maxRating", "7,5")
                .param("unrated", "false").param("genre", "Q123").param("director", "Q456"))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.total").value(26)).andExpect(jsonPath("$.number").value(1))
                .andExpect(jsonPath("$.hasNext").value(false)).andExpect(jsonPath("$.items[0].viewings").value(3))
                .andExpect(jsonPath("$.items[0].lastDate").isEmpty()).andExpect(jsonPath("$.items[0].year").isEmpty())
                .andExpect(jsonPath("$.items[0].ratingLabel").value("Deslike"))
                .andExpect(jsonPath("$.items[0].scoreTenths").doesNotExist())
                .andExpect(jsonPath("$.items[0].commandId").doesNotExist())
                .andExpect(jsonPath("$.reactions[*].label").value(contains("Deslike", "Uma vez só", "Like", "Amei")))
                .andExpect(jsonPath("$.reactions[0].minimumScore").value("0,0"))
                .andExpect(jsonPath("$.reactions[3].score").value("10,0"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))));
        verify(service).history(filter);
    }

    @Test void malformedHistoryFiltersReturnRecoverableJsonBeforeCallingTheService() throws Exception {
        for (var invalid : List.of(new String[]{"from", "not-a-date"}, new String[]{"to", "2026-02-30"},
                new String[]{"page", "1.5"}, new String[]{"page", "2147483648"},
                new String[]{"minCount", "9223372036854775808"}, new String[]{"unrated", "perhaps"})) {
            mvc.perform(get("/api/frontend/history").param(invalid[0], invalid[1]))
                    .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andExpect(jsonPath("$.message").value("Filtros inválidos: confira datas e números."))
                    .andExpect(jsonPath("$.reference").isString()).andExpect(jsonPath("$.reactions.length()").value(4));
        }
        verifyNoInteractions(service);
    }

    @Test void historyDomainErrorsAndDatabaseFailuresStayPrivateAndRecoverable() throws Exception {
        when(service.history(any())).thenThrow(new HistoryProblem(400, "Filtros inválidos."));
        mvc.perform(get("/api/frontend/history").param("sort", "invalid")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Filtros inválidos."))
                .andExpect(jsonPath("$.reactions.length()").value(4));
        doThrow(new DataAccessResourceFailureException("PRIVATE_DATABASE_DETAILS")).when(service).history(any());
        mvc.perform(get("/api/frontend/history")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("PRIVATE_DATABASE_DETAILS"))))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test void historyKeepsOriginHostCsrfAndReadOnlyMethods() throws Exception {
        mvc.perform(get("/api/frontend/history").header("Origin", "https://example.com")).andExpect(status().isForbidden());
        mvc.perform(get("/api/frontend/history").with(request -> { request.setServerName("example.com"); return request; })).andExpect(status().isForbidden());
        mvc.perform(post("/api/frontend/history")).andExpect(status().isForbidden());
        mvc.perform(post("/api/frontend/history").with(csrf())).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/app/history").param("page", "2")).andExpect(forwardedUrl("/ui/index.html"));
        verifyNoInteractions(service);
    }

    @Test void statisticsBindsInclusiveDatesAndExposesOnlyTheExplicitReadContract() throws Exception {
        var filter = new com.mayezer.streaminghistory.statistics.StatisticsData.Filter(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 2));
        when(service.statistics(filter)).thenReturn(new FrontendStatistics(
                new FrontendStatistics.Summary(2, 3, 1, "0,00", 4),
                List.of(new FrontendStatistics.Period(2026, 2, 3)),
                List.of(new FrontendStatistics.Genre("Q123", "<script>Gênero</script>", 1, 2),
                        new FrontendStatistics.Genre(null, null, 1, 1)), Instant.EPOCH));
        mvc.perform(get("/api/frontend/statistics").param("from", "2026-01-01").param("to", "2026-01-02"))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.summary.films").value(2)).andExpect(jsonPath("$.summary.viewings").value(3))
                .andExpect(jsonPath("$.summary.ratedFilms").value(1)).andExpect(jsonPath("$.summary.averageLabel").value("0,00"))
                .andExpect(jsonPath("$.summary.undatedViewings").value(4))
                .andExpect(jsonPath("$.summary.averageRating").doesNotExist())
                .andExpect(jsonPath("$.periods[0].year").value(2026)).andExpect(jsonPath("$.periods[0].films").value(2))
                .andExpect(jsonPath("$.periods[0].viewings").value(3))
                .andExpect(jsonPath("$.genres[0].id").value("Q123"))
                .andExpect(jsonPath("$.genres[0].label").value("<script>Gênero</script>"))
                .andExpect(jsonPath("$.genres[1].id").isEmpty()).andExpect(jsonPath("$.genres[1].label").isEmpty())
                .andExpect(jsonPath("$.generatedAt").value("1970-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.reactions").doesNotExist()).andExpect(jsonPath("$.movies").doesNotExist())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-"))))
                .andExpect(header().string("X-Frame-Options", "DENY"));
        verify(service).statistics(filter);
    }

    @Test void malformedStatisticsDatesReturnSafeJsonBeforeCallingTheService() throws Exception {
        for (var invalid : List.of(new String[]{"from", "not-a-date"}, new String[]{"to", "2026-02-30"})) {
            mvc.perform(get("/api/frontend/statistics").param(invalid[0], invalid[1]))
                    .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andExpect(jsonPath("$.message").value("Período inválido: confira as datas."))
                    .andExpect(jsonPath("$.reference").isString())
                    .andExpect(header().string("Cache-Control", containsString("no-store")));
        }
        verifyNoInteractions(service);
    }

    @Test void statisticsDomainAndReadFailuresStayPrivateAndRecoverable() throws Exception {
        when(service.statistics(any())).thenThrow(new HistoryProblem(400, "Período inválido."));
        mvc.perform(get("/api/frontend/statistics").param("from", "2026-12-31").param("to", "2026-01-01"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Período inválido."));
        doThrow(new DataAccessResourceFailureException("PRIVATE_DATABASE_DETAILS")).when(service).statistics(any());
        mvc.perform(get("/api/frontend/statistics")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("PRIVATE_DATABASE_DETAILS"))));
        doThrow(new IllegalStateException("PRIVATE_TRACE")).when(service).statistics(any());
        mvc.perform(get("/api/frontend/statistics")).andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("PRIVATE_TRACE"))));
    }

    @Test void statisticsKeepsOriginHostCsrfAndReadOnlyMethods() throws Exception {
        mvc.perform(get("/api/frontend/statistics").header("Origin", "https://example.com")).andExpect(status().isForbidden());
        mvc.perform(get("/api/frontend/statistics").with(request -> { request.setServerName("example.com"); return request; })).andExpect(status().isForbidden());
        mvc.perform(post("/api/frontend/statistics")).andExpect(status().isForbidden());
        mvc.perform(post("/api/frontend/statistics").with(csrf())).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/app/statistics").param("from", "2026-01-01")).andExpect(forwardedUrl("/ui/index.html"));
        verifyNoInteractions(service);
    }
}

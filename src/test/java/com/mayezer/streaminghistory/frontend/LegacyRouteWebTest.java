package com.mayezer.streaminghistory.frontend;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({LegacyRouteController.class, FrontendController.class})
@Import(SecurityConfiguration.class)
class LegacyRouteWebTest {
    @Autowired MockMvc mvc;

    @ParameterizedTest
    @CsvSource({"/,/app/", "/history,/app/history", "/statistics,/app/statistics",
            "/movies/search,/app/movies/search", "/movies/new,/app/movies/new", "/movies/123,/app/movies/123",
            "/viewings/new,/app/viewings/new", "/viewings/123/edit,/app/viewings/123/edit",
            "/viewings/123/delete,/app/viewings/123/delete", "/catalog/search,/app/catalog/search",
            "/catalog/Q123,/app/catalog/Q123", "/imports,/app/imports", "/imports/123,/app/imports/123",
            "/imports/123/items/456,/app/imports/123/items/456", "/recommendations,/app/recommendations",
            "/recommendations/rewatch,/app/recommendations/rewatch", "/recommendations/model,/app/recommendations/model",
            "/recommendations/training,/app/recommendations/training", "/recommendations/comparison,/app/recommendations/comparison",
            "/recommendations/feedback,/app/recommendations/feedback", "/recommendations/learning,/app/recommendations/model",
            "/recommendations/Q123/availability,/app/recommendations/Q123/availability",
            "/recommendations/Q123/rating,/app/recommendations/Q123/rating", "/data,/app/data",
            "/data/export,/api/frontend/data/export"})
    void bookmarkedPagesPreserveEncodedQueriesAndNeverRenderTheOldInterface(String oldPath, String newPath) throws Exception {
        String query = "?title=Filme%20%26%20memoria&genre=Q123&page=2";
        mvc.perform(get(java.net.URI.create(oldPath + query))).andExpect(status().isFound())
                .andExpect(header().string("Location", newPath + query)).andExpect(content().string(""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/movies", "/movies/123/rating", "/movies/123/rating/delete", "/viewings",
            "/viewings/123/edit", "/viewings/123/delete", "/catalog/Q123/select", "/imports",
            "/imports/123/process", "/imports/123/items/456", "/recommendations/refresh",
            "/recommendations/Q123/interest", "/recommendations/model/activate",
            "/recommendations/training/snapshot", "/data/restore/validate", "/data/restore/confirm"})
    void retiredFormsRequireCsrfAndReturnAnExplicitFailureWithoutRedirectingWrites(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf())).andExpect(status().isGone())
                .andExpect(jsonPath("$.url").value("/app/")).andExpect(header().doesNotExist("Location"));
        mvc.perform(post(path).with(csrf()).header("Origin", "https://example.com")).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/app", "/app/", "/app/history", "/app/imports/123/items/456", "/app/unknown"})
    void theApplicationShellHandlesDirectNavigation(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/ui/index.html"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/css/app.css", "/js/recommendations.js", "/js/availability.js", "/ui/classic.js", "/ui/classic-theme.css", "/not-a-page"})
    void retiredAssetsAndUnknownServerPagesStayMissing(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }
}

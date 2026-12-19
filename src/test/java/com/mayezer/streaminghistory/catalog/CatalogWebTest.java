package com.mayezer.streaminghistory.catalog;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import com.mayezer.streaminghistory.config.SecurityConfiguration;
import com.mayezer.streaminghistory.history.HistoryService;
import static com.mayezer.streaminghistory.catalog.CatalogData.*;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CatalogController.class)
@Import({SecurityConfiguration.class, CatalogWebTest.Configuration.class})
class CatalogWebTest {
    static final UUID MOVIE = UUID.fromString("00000000-0000-0000-0000-000000900001");
    @Autowired MockMvc mvc;
    @Test void rendersSearchDetailAttributionDatesAndEscapedExternalContent() throws Exception {
        mvc.perform(get("/catalog/search")).andExpect(status().isOk());
        mvc.perform(get("/catalog/search").param("title", "Fictício").param("movieId", MOVIE.toString()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>"))))
                .andExpect(content().string(containsString("Próxima")))
                .andExpect(content().string(containsString("CC0")));
        mvc.perform(get("/catalog/Q900001").param("movieId", MOVIE.toString()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Confirmo")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("Cache desatualizado")))
                .andExpect(content().string(containsString("&lt;script&gt;")))
                .andExpect(content().string(not(containsString("<script>"))));
    }
    @Test void selectionRequiresCsrfConfirmationAndRedirectsWith303() throws Exception {
        mvc.perform(post("/catalog/Q900001/select").param("confirmed", "true")).andExpect(status().isForbidden());
        mvc.perform(post("/catalog/Q900001/select").with(csrf())).andExpect(status().isUnprocessableContent());
        mvc.perform(post("/catalog/Q900001/select").with(csrf()).param("confirmed", "true"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/movies/" + MOVIE));
    }
    @Test void malformedIdsFiltersAndDisabledCatalogHaveSafePortugueseErrors() throws Exception {
        mvc.perform(get("/catalog/invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/catalog/search").param("year", "abc")).andExpect(status().isBadRequest());
        mvc.perform(get("/catalog/search").param("title", "Outra busca"))
                .andExpect(status().isServiceUnavailable()).andExpect(content().string(containsString("histórico local")));
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration {
        @Bean HistoryService history() {
            return new HistoryService(null) {
                @Override public com.mayezer.streaminghistory.history.HistoryData.Movie movie(UUID id) {
                    return new com.mayezer.streaminghistory.history.HistoryData.Movie(id, "Local fictício", null);
                }
            };
        }
        @Bean CatalogService catalog() {
            var repository = new CatalogRepository(null) {
                @Override public Optional<Snapshot> snapshot(String id) {
                    var film = new Film(id, "<script>título</script>", null, null, null,
                            "<script>descrição</script>", List.of(new Named("Q900002", "<script>gênero</script>")), List.of(), 7);
                    return Optional.of(new Snapshot(film, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z")));
                }
                @Override public Optional<UUID> localId(String id) { return Optional.empty(); }
                @Override public UUID associate(String id, UUID target) { return MOVIE; }
            };
            return new CatalogService(null, repository, false) {
                @Override public Results search(String title, Integer year, int page) {
                    if (!title.equals("Fictício")) return super.search(title, year, page);
                    return new Results(List.of(repository.snapshot("Q900001").orElseThrow()), page, true, "Fonte indisponível; cache anterior");
                }
            };
        }
    }
}
